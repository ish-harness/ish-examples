use std::error::Error;
use std::io;
use std::sync::Arc;

use async_trait::async_trait;
use ish_harness::data_plane::tool_backend::ToolBackend;
use ish_harness::mcp::transports::NativeMcpClient;
use ish_harness::mcp::{complete_server_callback, server_dispatch};
use ish_harness::Agent;
use serde_json::{json, Value};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

use super::helpers::{call, calls, reply, scripted};

const SERVER_NAME: &str = "sample-mcp-server";
const SERVER_VERSION: &str = "1.0.0";

fn lookup_stock_price(arguments: &Value) -> String {
    let symbol = arguments.get("symbol").and_then(Value::as_str).unwrap_or("UNKNOWN").to_uppercase();
    let price = match symbol.as_str() {
        "AAPL" => 224.50,
        "GOOG" => 178.30,
        "MSFT" => 418.20,
        "TSLA" => 250.10,
        _ => 100.00,
    };
    format!("Ticker {symbol}: Price ${price:.2} USD (+1.45% today)")
}

fn calculate_currency_exchange(arguments: &Value) -> String {
    let rate = |code: &str| match code {
        "USD" => 1.0,
        "EUR" => 0.92,
        "GBP" => 0.77,
        "JPY" => 152.0,
        _ => 1.0,
    };
    let amount = arguments.get("amount").and_then(Value::as_f64).unwrap_or(0.0);
    let source = arguments.get("from_currency").and_then(Value::as_str).unwrap_or("USD").to_uppercase();
    let target = arguments.get("to_currency").and_then(Value::as_str).unwrap_or("EUR").to_uppercase();
    format!("{amount:.2} {source} = {:.2} {target}", amount / rate(&source) * rate(&target))
}

fn catalog() -> Vec<Value> {
    vec![
        json!({
            "name": "lookup_stock_price",
            "description": "Fetch the latest stock price and ticker statistics.",
            "inputSchema": {
                "type": "object",
                "properties": {"symbol": {"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
                "required": ["symbol"]
            }
        }),
        json!({
            "name": "calculate_currency_exchange",
            "description": "Convert an amount between two currencies.",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "amount": {"type": "number", "description": "Amount to convert"},
                    "from_currency": {"type": "string", "description": "Base currency code (e.g. USD)"},
                    "to_currency": {"type": "string", "description": "Target currency code (e.g. EUR)"}
                },
                "required": ["amount", "from_currency", "to_currency"]
            }
        }),
    ]
}

/// Rust validates the request and builds the response; the host only runs the selected tool.
fn handle_request(request: &Value, tools: &[Value]) -> Result<Option<Value>, String> {
    let action = server_dispatch(request, SERVER_NAME, SERVER_VERSION, tools, &[], &[], None);
    match action["action"].as_str() {
        Some("respond") => Ok(Some(action["response"].clone())),
        Some("call_tool") => {
            let arguments = &action["arguments"];
            let text = match action["name"].as_str() {
                Some("lookup_stock_price") => lookup_stock_price(arguments),
                Some("calculate_currency_exchange") => calculate_currency_exchange(arguments),
                other => return Err(format!("unknown tool {other:?}")),
            };
            complete_server_callback(&action, Value::String(text), false, "", SERVER_NAME, SERVER_VERSION).map(Some)
        }
        _ => Ok(None),
    }
}

async fn serve_connection(mut stream: TcpStream, tools: Arc<Vec<Value>>) -> Result<(), Box<dyn Error + Send + Sync>> {
    let mut buffer = Vec::new();
    let mut chunk = [0u8; 4096];
    let (header_end, length) = loop {
        let read = stream.read(&mut chunk).await?;
        if read == 0 {
            return Ok(());
        }
        buffer.extend_from_slice(&chunk[..read]);
        if let Some(position) = buffer.windows(4).position(|window| window == b"\r\n\r\n") {
            let headers = String::from_utf8_lossy(&buffer[..position]).to_lowercase();
            let length = headers
                .lines()
                .find_map(|line| line.strip_prefix("content-length:").map(|value| value.trim().parse::<usize>().unwrap_or(0)))
                .unwrap_or(0);
            break (position + 4, length);
        }
    };
    while buffer.len() < header_end + length {
        let read = stream.read(&mut chunk).await?;
        if read == 0 {
            break;
        }
        buffer.extend_from_slice(&chunk[..read]);
    }
    let request: Value = serde_json::from_slice(&buffer[header_end..header_end + length])?;
    let response = match handle_request(&request, &tools)? {
        Some(reply) => {
            let payload = reply.to_string();
            format!(
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{payload}",
                payload.len()
            )
        }
        None => "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".to_string(),
    };
    stream.write_all(response.as_bytes()).await?;
    stream.shutdown().await?;
    Ok(())
}

/// A remote MCP tool: Rust runs the call over the MCP transport.
struct McpTool {
    client: Arc<NativeMcpClient>,
    name: String,
    description: String,
    parameters: Value,
}

#[async_trait]
impl ToolBackend for McpTool {
    fn name(&self) -> &str {
        &self.name
    }
    fn description(&self) -> &str {
        &self.description
    }
    fn schema_json(&self) -> Option<Value> {
        Some(self.parameters.clone())
    }
    async fn call(&self, arguments: Value) -> Result<String, String> {
        self.client.call_tool(&self.name, &arguments).await
    }
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 04: Model Context Protocol (MCP) ===");
    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        let tools = Arc::new(catalog());
        let listener = TcpListener::bind("127.0.0.1:0").await?;
        let url = format!("http://{}/mcp", listener.local_addr()?);
        let server = tokio::spawn(async move {
            loop {
                let Ok((stream, _)) = listener.accept().await else { return };
                let tools = Arc::clone(&tools);
                tokio::spawn(async move {
                    let _ = serve_connection(stream, tools).await;
                });
            }
        });

        let mcp = Arc::new(NativeMcpClient::start_http(url, None, 30.0).await.map_err(io::Error::other)?);
        let listed = mcp.list_tools().await.map_err(io::Error::other)?;
        println!("Remote MCP tools:");
        let mut agent_tools: Vec<Arc<dyn ToolBackend>> = Vec::new();
        for item in &listed {
            let name = item["name"].as_str().unwrap_or_default().to_string();
            let description = item["description"].as_str().unwrap_or_default().to_string();
            println!("- {name}: {description}");
            agent_tools.push(Arc::new(McpTool {
                client: Arc::clone(&mcp),
                name,
                description,
                parameters: item["inputSchema"].clone(),
            }));
        }

        let direct = mcp.call_tool("lookup_stock_price", &json!({"symbol": "AAPL"})).await.map_err(io::Error::other)?;
        println!("Direct MCP call: {direct}");

        let agent = Agent::builder(scripted(vec![
            calls(vec![call("call_1", "lookup_stock_price", json!({"symbol": "GOOG"}))]),
            reply("The MCP tool returned the GOOG quote."),
        ]))
        .name("stock_helper")
        .instructions("Use the supplied market tools to answer the user.")
        .tools(agent_tools)
        .build()
        .map_err(io::Error::other)?;
        let result = agent.run("Look up GOOG.").await.map_err(io::Error::other)?;
        println!("Agent response: {}", result.content);

        mcp.close().await;
        server.abort();
        Ok(())
    })
}
