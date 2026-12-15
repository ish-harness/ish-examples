//! Small helpers shared by the examples: a host tool built from a closure, a scripted host model and
//! canonical JSON output.
use std::collections::{BTreeMap, VecDeque};
use std::sync::Mutex;

use ish_harness::{
    Error, HostTool, Json, ModelHandler, ModelResponse, ToolCall, ToolDescriptor, ToolHandler,
};
use serde::Serialize;
use serde_json::{json, Value};

/// A host tool: the descriptor Rust shows the model and the blocking handler that runs it.
pub fn host_tool(
    name: &str,
    description: &str,
    parameters: Value,
    run: impl Fn(Value) -> String + Send + Sync + 'static,
) -> HostTool {
    HostTool {
        descriptor: descriptor(name, description, parameters),
        handler: ToolHandler::blocking(move |_name, arguments, _cancel| {
            Ok(Json::String(run(arguments)))
        }),
    }
}

/// A tool descriptor with the JSON-schema parameters of the tool.
pub fn descriptor(name: &str, description: &str, parameters: Value) -> ToolDescriptor {
    let parameters: BTreeMap<String, Json> = serde_json::from_value(parameters).unwrap_or_default();
    ToolDescriptor {
        name: Some(name.into()),
        description: Some(description.into()),
        parameters: Some(parameters),
        ..Default::default()
    }
}

/// The tool descriptors Rust returned (memory, sandbox or MCP tools) as the descriptors of an agent request.
pub fn descriptors<T: Serialize>(tools: &[T]) -> Result<Vec<ToolDescriptor>, serde_json::Error> {
    tools
        .iter()
        .map(|tool| serde_json::from_value(serde_json::to_value(tool)?))
        .collect()
}

/// A scripted host model: each call to the model returns the next reply.
pub fn scripted(responses: Vec<ModelResponse>) -> ModelHandler {
    let replies = Mutex::new(VecDeque::from(responses));
    ModelHandler::blocking(move |_request, _chunks, _cancel| {
        replies
            .lock()
            .unwrap()
            .pop_front()
            .ok_or_else(|| Error::new("the scripted model has no reply left", None, None, None))
    })
}

/// A model reply that calls tools.
pub fn calls(tool_calls: Vec<ToolCall>) -> ModelResponse {
    ModelResponse {
        tool_calls: Some(tool_calls),
        ..Default::default()
    }
}

/// A model reply with the final answer.
pub fn reply(content: &str) -> ModelResponse {
    ModelResponse {
        content: Some(content.into()),
        ..Default::default()
    }
}

/// One tool call of a model reply.
pub fn call(name: &str, arguments: Value) -> ToolCall {
    ToolCall {
        name: Some(name.into()),
        arguments: Some(arguments),
        ..Default::default()
    }
}

/// Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints.
pub fn canonical(value: &Value) -> String {
    fn normalize(value: &Value) -> Value {
        match value {
            Value::Object(map) => {
                let mut keys: Vec<&String> = map.keys().collect();
                keys.sort();
                Value::Object(
                    keys.into_iter()
                        .map(|key| (key.clone(), normalize(&map[key])))
                        .collect(),
                )
            }
            Value::Array(items) => Value::Array(items.iter().map(normalize).collect()),
            Value::Number(number) => match number.as_f64() {
                Some(float) if number.is_f64() && float.fract() == 0.0 && float.abs() < 1e15 => {
                    json!(float as i64)
                }
                _ => value.clone(),
            },
            other => other.clone(),
        }
    }
    serde_json::to_string(&normalize(value)).unwrap_or_default()
}
