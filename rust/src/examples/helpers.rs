//! Small helpers shared by the examples: host tools, a scripted model and canonical JSON output.
use std::sync::Arc;

use async_trait::async_trait;
use ish_harness::data_plane::tool_backend::ToolBackend;
use ish_harness::{MockModel, ModelResponse, ToolCall};
use serde_json::{json, Value};

type ToolFn = dyn Fn(Value) -> Result<String, String> + Send + Sync;

/// A host tool the agent's model can call.
pub struct FnTool {
    name: String,
    description: String,
    parameters: Value,
    requires_approval: bool,
    approved: std::sync::Mutex<Vec<Value>>,
    execute: Box<ToolFn>,
}

impl FnTool {
    pub fn new(
        name: &str,
        description: &str,
        parameters: Value,
        execute: impl Fn(Value) -> Result<String, String> + Send + Sync + 'static,
    ) -> Arc<dyn ToolBackend> {
        Arc::new(Self {
            name: name.into(),
            description: description.into(),
            parameters,
            requires_approval: false,
            approved: Default::default(),
            execute: Box::new(execute),
        })
    }

    /// A tool whose calls pause the run until a human approves them. A call whose arguments equal
    /// one of `approved` (the request's `approved_actions` arguments) runs, once per entry.
    pub fn with_approval(
        name: &str,
        description: &str,
        parameters: Value,
        approved: Vec<Value>,
        execute: impl Fn(Value) -> Result<String, String> + Send + Sync + 'static,
    ) -> Arc<dyn ToolBackend> {
        Arc::new(Self {
            name: name.into(),
            description: description.into(),
            parameters,
            requires_approval: true,
            approved: std::sync::Mutex::new(approved),
            execute: Box::new(execute),
        })
    }
}

#[async_trait]
impl ToolBackend for FnTool {
    fn name(&self) -> &str {
        &self.name
    }
    fn description(&self) -> &str {
        &self.description
    }
    fn schema_json(&self) -> Option<Value> {
        Some(self.parameters.clone())
    }
    fn requires_approval(&self) -> Result<bool, String> {
        Ok(self.requires_approval)
    }
    fn approval_granted_for(&self, arguments: &Value) -> bool {
        let mut approved = self.approved.lock().unwrap();
        match approved.iter().position(|value| value == arguments) {
            Some(index) => {
                approved.remove(index);
                true
            }
            None => false,
        }
    }
    async fn call(&self, arguments: Value) -> Result<String, String> {
        (self.execute)(arguments)
    }
}

/// One model tool call.
pub fn call(id: &str, name: &str, arguments: Value) -> ToolCall {
    ToolCall { id: id.into(), name: name.into(), arguments }
}

fn response(content: Option<String>, tool_calls: Vec<ToolCall>) -> ModelResponse {
    ModelResponse {
        content,
        tool_calls,
        prompt_tokens: 1,
        cached_prompt_tokens: 0,
        cache_write_tokens: 0,
        completion_tokens: 1,
        reasoning_tokens: 0,
        total_tokens: 2,
        latency_ms: 0.0,
        provider: Some("scripted".into()),
        model: Some("scripted".into()),
        estimated_cost_usd: None,
        cost_rate_provenance: None,
    }
}

/// A model turn that calls tools.
pub fn calls(tool_calls: Vec<ToolCall>) -> ModelResponse {
    response(None, tool_calls)
}

/// A final model answer.
pub fn reply(content: &str) -> ModelResponse {
    response(Some(content.into()), vec![])
}

/// A model that answers from a fixed list of responses, one per model turn.
pub fn scripted(responses: Vec<ModelResponse>) -> Arc<MockModel> {
    Arc::new(MockModel::new(responses))
}

/// Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints.
pub fn canonical(value: &Value) -> String {
    fn normalize(value: &Value) -> Value {
        match value {
            Value::Object(map) => {
                let mut keys: Vec<&String> = map.keys().collect();
                keys.sort();
                Value::Object(keys.into_iter().map(|k| (k.clone(), normalize(&map[k]))).collect())
            }
            Value::Array(items) => Value::Array(items.iter().map(normalize).collect()),
            Value::Number(n) => match n.as_f64() {
                Some(f) if n.is_f64() && f.fract() == 0.0 && f.abs() < 1e15 => json!(f as i64),
                _ => value.clone(),
            },
            other => other.clone(),
        }
    }
    normalize(value).to_string()
}

type SubagentFn = dyn Fn(&str) -> Result<String, String> + Send + Sync;

struct SubagentTable(Vec<(String, Box<SubagentFn>)>);

#[async_trait]
impl ish_harness::subagents::HostSubagentInvoker for SubagentTable {
    async fn invoke(&self, invocation: ish_harness::subagents::HostSubagentInvocation) -> Result<String, String> {
        let (_, run) = self
            .0
            .iter()
            .find(|(name, _)| *name == invocation.subagent_name)
            .ok_or_else(|| format!("host subagent '{}' is not registered", invocation.subagent_name))?;
        run(&invocation.prompt)
    }
}

/// The model-facing `task` tool that Rust dispatches to host subagents (name, description, handler).
pub fn host_subagents(
    agent_name: &str,
    subagents: Vec<(&str, &str, Box<SubagentFn>)>,
) -> Result<Arc<dyn ToolBackend>, String> {
    let descriptors: Vec<Value> = subagents
        .iter()
        .map(|(name, description, _)| json!({"name": name, "description": description}))
        .collect();
    let table = SubagentTable(subagents.into_iter().map(|(name, _, run)| (name.to_string(), run)).collect());
    let state = ish_harness::subagents::DelegationState::root(agent_name, 3);
    ish_harness::subagents::build_host_dispatch_tool(
        &Value::Array(descriptors),
        Arc::new(table),
        &state,
        false,
        ish_harness::subagents::HostDispatchToolOptions::default(),
    )?
    .ok_or_else(|| "no subagents declared".to_string())
}

/// One parsed HTTP/1.1 request: method, request target and body.
pub struct HttpRequest {
    pub method: String,
    pub target: String,
    pub body: Vec<u8>,
}

/// Reads one HTTP/1.1 request (head and `Content-Length` body) from a connection.
pub async fn read_http_request(stream: &mut tokio::net::TcpStream) -> Result<Option<HttpRequest>, std::io::Error> {
    use tokio::io::AsyncReadExt;
    let mut buffer = Vec::new();
    let mut chunk = [0u8; 4096];
    let (header_end, length, request_line) = loop {
        let read = stream.read(&mut chunk).await?;
        if read == 0 {
            return Ok(None);
        }
        buffer.extend_from_slice(&chunk[..read]);
        if let Some(position) = buffer.windows(4).position(|window| window == b"\r\n\r\n") {
            let head = String::from_utf8_lossy(&buffer[..position]).to_string();
            let length = head
                .to_lowercase()
                .lines()
                .find_map(|line| line.strip_prefix("content-length:").map(|value| value.trim().parse::<usize>().unwrap_or(0)))
                .unwrap_or(0);
            break (position + 4, length, head.lines().next().unwrap_or_default().to_string());
        }
    };
    while buffer.len() < header_end + length {
        let read = stream.read(&mut chunk).await?;
        if read == 0 {
            break;
        }
        buffer.extend_from_slice(&chunk[..read]);
    }
    let mut parts = request_line.split_whitespace();
    Ok(Some(HttpRequest {
        method: parts.next().unwrap_or_default().to_string(),
        target: parts.next().unwrap_or_default().to_string(),
        body: buffer[header_end..(header_end + length).min(buffer.len())].to_vec(),
    }))
}

/// A response from `http_get` or `http_post`: status, content type and body text.
pub struct HttpReply {
    pub status: u16,
    pub content_type: String,
    pub body: String,
}

async fn http_exchange(port: u16, request: String) -> Result<HttpReply, std::io::Error> {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let mut stream = tokio::net::TcpStream::connect(("127.0.0.1", port)).await?;
    stream.write_all(request.as_bytes()).await?;
    let mut raw = Vec::new();
    stream.read_to_end(&mut raw).await?;
    let text = String::from_utf8_lossy(&raw).to_string();
    let (head, body) = text.split_once("\r\n\r\n").unwrap_or((&text, ""));
    let status = head.split_whitespace().nth(1).and_then(|code| code.parse().ok()).unwrap_or(0);
    let content_type = head
        .lines()
        .find_map(|line| {
            let (name, value) = line.split_once(':')?;
            name.eq_ignore_ascii_case("content-type").then(|| value.trim().split(';').next().unwrap_or_default().to_string())
        })
        .unwrap_or_default();
    Ok(HttpReply { status, content_type, body: body.to_string() })
}

/// `GET target` on a local port.
pub async fn http_get(port: u16, target: &str) -> Result<HttpReply, std::io::Error> {
    http_exchange(port, format!("GET {target} HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n")).await
}

/// `POST target` with a JSON body on a local port.
pub async fn http_post(port: u16, target: &str, body: &str) -> Result<HttpReply, std::io::Error> {
    http_exchange(
        port,
        format!(
            "POST {target} HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
            body.len()
        ),
    )
    .await
}
