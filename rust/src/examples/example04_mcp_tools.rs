//! Example 04: serve and use Model Context Protocol (MCP) tools.
//!
//! The example serves two tools with an McpServer over a local HTTP endpoint (Rust validates
//! every request and builds every response), loads them back with an McpClient, calls one
//! directly, and then gives the same Rust-described tools to an agent backed by a scripted
//! host model. It runs without an API key.
use std::collections::BTreeMap;
use std::error::Error;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ClientOptions, IshClient, McpClient, McpServer,
    McpServerCreateRequest, McpServerHandleRequest, McpServerRegisterRequest,
    McpTransportAgentToolsRequest, McpTransportCallToolRequest, McpTransportStartRequest,
    ToolHandler,
};
use serde_json::{json, Value};

use super::helpers::{call, calls, reply, scripted};

/// A tool function: the arguments in, the result text out.
type ToolFunction = fn(&Value) -> String;

fn price_of(symbol: &str) -> f64 {
    match symbol {
        "AAPL" => 224.50,
        "GOOG" => 178.30,
        "MSFT" => 418.20,
        "TSLA" => 250.10,
        _ => 100.00,
    }
}

fn rate_of(currency: &str) -> f64 {
    match currency {
        "EUR" => 0.92,
        "GBP" => 0.77,
        "JPY" => 152.0,
        _ => 1.0,
    }
}

fn lookup_stock_price(arguments: &Value) -> String {
    let symbol = arguments["symbol"]
        .as_str()
        .unwrap_or("UNKNOWN")
        .to_uppercase();
    format!(
        "Ticker {symbol}: Price ${:.2} USD (+1.45% today)",
        price_of(&symbol)
    )
}

fn calculate_currency_exchange(arguments: &Value) -> String {
    let amount = arguments["amount"].as_f64().unwrap_or(0.0);
    let source = arguments["from_currency"]
        .as_str()
        .unwrap_or("USD")
        .to_uppercase();
    let target = arguments["to_currency"]
        .as_str()
        .unwrap_or("EUR")
        .to_uppercase();
    let converted = amount / rate_of(&source) * rate_of(&target);
    format!("{amount:.2} {source} = {converted:.2} {target}")
}

/// Registers both tools and returns the server with the handler for each registered name.
fn build_server(
    client: &IshClient,
) -> Result<(McpServer, BTreeMap<String, ToolHandler>), Box<dyn Error>> {
    let server = McpServer::create(
        client,
        McpServerCreateRequest {
            server_name: Some("sample-mcp-server".into()),
            server_version: Some("1.0.0".into()),
            ..Default::default()
        },
    )?;
    let mut handlers = BTreeMap::new();
    let tools: [(Value, ToolFunction); 2] = [
        (
            json!({
                "name": "lookup_stock_price",
                "description": "Fetch the latest stock price and ticker statistics.",
                "inputSchema": {
                    "type": "object",
                    "properties": {"symbol": {"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
                    "required": ["symbol"],
                },
            }),
            lookup_stock_price,
        ),
        (
            json!({
                "name": "calculate_currency_exchange",
                "description": "Convert an amount between two currencies.",
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "amount": {"type": "number", "description": "Amount to convert"},
                        "from_currency": {"type": "string", "description": "Base currency code (e.g. USD)"},
                        "to_currency": {"type": "string", "description": "Target currency code (e.g. EUR)"},
                    },
                    "required": ["amount", "from_currency", "to_currency"],
                },
            }),
            calculate_currency_exchange,
        ),
    ];
    for (descriptor, function) in tools {
        let registered = server.register(McpServerRegisterRequest {
            kind: Some("tool".into()),
            descriptor: Some(descriptor),
            has_handler: Some(true),
            ..Default::default()
        })?;
        handlers.insert(
            registered.handler.unwrap_or_default(),
            ToolHandler::blocking(move |_name, arguments, _cancel| {
                Ok(Value::String(function(&arguments)))
            }),
        );
    }
    Ok((server, handlers))
}

/// Reads one HTTP request and returns its body.
fn read_body(stream: &mut TcpStream) -> std::io::Result<Vec<u8>> {
    let mut data = Vec::new();
    let mut chunk = [0u8; 4096];
    let header_end = loop {
        if let Some(position) = data.windows(4).position(|window| window == b"\r\n\r\n") {
            break position + 4;
        }
        let read = stream.read(&mut chunk)?;
        if read == 0 {
            return Ok(Vec::new());
        }
        data.extend_from_slice(&chunk[..read]);
    };
    let head = String::from_utf8_lossy(&data[..header_end]).to_lowercase();
    let length = head
        .lines()
        .find_map(|line| {
            line.strip_prefix("content-length:")
                .map(|value| value.trim().parse::<usize>().unwrap_or(0))
        })
        .unwrap_or(0);
    while data.len() < header_end + length {
        let read = stream.read(&mut chunk)?;
        if read == 0 {
            break;
        }
        data.extend_from_slice(&chunk[..read]);
    }
    Ok(data[header_end..].to_vec())
}

fn serve(
    mut stream: TcpStream,
    server: &McpServer,
    handlers: &BTreeMap<String, ToolHandler>,
) -> Result<(), Box<dyn Error>> {
    let body = read_body(&mut stream)?;
    let request: Value = serde_json::from_slice(&body)?;
    let response = server
        .handle(
            McpServerHandleRequest {
                request: Some(request),
                ..Default::default()
            },
            handlers.clone(),
            None,
        )?
        .response;
    match response {
        None => stream.write_all(b"HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")?,
        Some(response) => {
            let payload = serde_json::to_vec(&response)?;
            write!(
                stream,
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                payload.len()
            )?;
            stream.write_all(&payload)?;
        }
    }
    Ok(())
}

struct HttpEndpoint {
    port: u16,
    stop: Arc<AtomicBool>,
    thread: JoinHandle<()>,
}

fn start_http(
    server: &McpServer,
    handlers: BTreeMap<String, ToolHandler>,
) -> std::io::Result<HttpEndpoint> {
    let listener = TcpListener::bind("127.0.0.1:0")?;
    let port = listener.local_addr()?.port();
    let stop = Arc::new(AtomicBool::new(false));
    let (flag, server) = (stop.clone(), server.clone());
    let thread = std::thread::spawn(move || {
        for stream in listener.incoming() {
            if flag.load(Ordering::SeqCst) {
                break;
            }
            if let Ok(stream) = stream {
                let _ = serve(stream, &server, &handlers);
            }
        }
    });
    Ok(HttpEndpoint { port, stop, thread })
}

impl HttpEndpoint {
    fn shutdown(self) {
        self.stop.store(true, Ordering::SeqCst);
        let _ = TcpStream::connect(("127.0.0.1", self.port));
        let _ = self.thread.join();
    }
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 04: Model Context Protocol (MCP) ===");
    let client = IshClient::open(ClientOptions::default())?;
    let (server, server_handlers) = build_server(&client)?;
    let http = start_http(&server, server_handlers)?;
    let mut mcp: Option<McpClient> = None;
    let outcome = (|| -> Result<(), Box<dyn Error>> {
        let remote = McpClient::create(
            &client,
            McpTransportStartRequest {
                url: Some(format!("http://127.0.0.1:{}/mcp", http.port)),
                ..Default::default()
            },
        )?;
        let remote = mcp.insert(remote);
        let tools = remote
            .agent_tools(McpTransportAgentToolsRequest::default(), None)?
            .tools
            .unwrap_or_default();
        println!("Remote MCP tools:");
        for item in &tools {
            println!(
                "- {}: {}",
                item.name.as_deref().unwrap_or_default(),
                item.description.as_deref().unwrap_or_default()
            );
        }

        let direct = remote.call_tool(McpTransportCallToolRequest {
            name: Some("lookup_stock_price".into()),
            arguments: Some(json!({"symbol": "AAPL"})),
            ..Default::default()
        })?;
        println!("Direct MCP call: {}", direct.text.unwrap_or_default());

        let request = AgentRunRequest {
            agent_name: Some("stock_helper".into()),
            system_prompt: Some("Use the supplied market tools to answer the user.".into()),
            user_prompt: Some("Look up GOOG.".into()),
            tools: Some(tools),
            ..Default::default()
        };
        let handlers = AgentHandlers {
            model: Some(scripted(vec![
                calls(vec![call(
                    "call_1",
                    "lookup_stock_price",
                    json!({"symbol": "GOOG"}),
                )]),
                reply("The MCP tool returned the GOOG quote."),
            ])),
            ..Default::default()
        };
        let result = client.agent_run(request, handlers, None)?;
        println!("Agent response: {}", result.content.unwrap_or_default());
        Ok(())
    })();
    if let Some(remote) = mcp {
        remote.close()?;
    }
    http.shutdown();
    server.close()?;
    client.close()?;
    outcome
}
