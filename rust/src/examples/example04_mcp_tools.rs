//! Example 04: serve and use Model Context Protocol (MCP) tools.
//!
//! The example serves two plain-function tools with an McpServer over a local HTTP endpoint (Rust
//! validates every request and builds every response), lists them back with an McpClient, calls one
//! directly, and then gives the same MCP client to an agent (Agent::mcp_clients) backed by a scripted
//! host model. It runs without an API key.
use std::error::Error;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};

use ish_harness::errors;
use ish_harness::types::{McpTransportCallToolRequest, ModelResponse};
use ish_harness::{
    Agent, Cancellation, McpClient, McpClientOptions, McpServer, McpServerOptions, Tool,
};
use serde_json::{json, Value};

use super::helpers::{scripted, tool_call, Args};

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

fn text<'a>(arguments: &'a Args, key: &str, default: &'a str) -> &'a str {
    arguments
        .get(key)
        .and_then(Value::as_str)
        .unwrap_or(default)
}

fn lookup_stock_price(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    let symbol = text(&arguments, "symbol", "UNKNOWN").to_uppercase();
    Ok(format!(
        "Ticker {symbol}: Price ${:.2} USD (+1.45% today)",
        price_of(&symbol)
    ))
}

fn calculate_currency_exchange(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    let amount = arguments
        .get("amount")
        .and_then(Value::as_f64)
        .unwrap_or(0.0);
    let source = text(&arguments, "from_currency", "USD").to_uppercase();
    let target = text(&arguments, "to_currency", "EUR").to_uppercase();
    let converted = amount / rate_of(&source) * rate_of(&target);
    Ok(format!("{amount:.2} {source} = {converted:.2} {target}"))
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
    tools: [&Tool; 2],
) -> Result<(), Box<dyn Error>> {
    let body = read_body(&mut stream)?;
    let request: Value = serde_json::from_slice(&body)?;
    match server.handle(request, tools)? {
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

/// The client side: list the served tools, call one directly, then let an agent use them.
fn use_tools(port: u16) -> Result<(), Box<dyn Error>> {
    let remote = McpClient::new(McpClientOptions::new().url(format!("http://127.0.0.1:{port}/mcp")))?;
    let outcome = (|| -> Result<(), Box<dyn Error>> {
        println!("Remote MCP tools:");
        for item in remote.tools()? {
            println!(
                "- {}: {}",
                item["name"].as_str().unwrap_or_default(),
                item["description"].as_str().unwrap_or_default()
            );
        }

        let direct = remote.call_tool_with(
            "lookup_stock_price",
            McpTransportCallToolRequest::new().arguments(json!({"symbol": "AAPL"})),
        )?;
        println!("Direct MCP call: {}", direct.text);

        let agent = Agent::new()
            .name("stock_helper")
            .instructions("Use the supplied market tools to answer the user.")
            .mcp_clients([&remote])
            .model_handler(scripted([
                tool_call("call_1", "lookup_stock_price", json!({"symbol": "GOOG"})),
                ModelResponse::new().content("The MCP tool returned the GOOG quote."),
            ]));
        let result = agent.run("Look up GOOG.")?;
        println!("Agent response: {}", result.content);
        Ok(())
    })();
    remote.close()?;
    outcome
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 04: Model Context Protocol (MCP) ===");
    let server = McpServer::new(
        McpServerOptions::new()
            .server_name("sample-mcp-server")
            .server_version("1.0.0"),
    )?;
    let stock_price = Tool::new(
        "lookup_stock_price",
        "Fetch the latest stock price and ticker statistics.",
        "symbol: string",
        lookup_stock_price,
    );
    let exchange = Tool::new(
        "calculate_currency_exchange",
        "Convert an amount between two currencies.",
        "amount: number, from_currency: string, to_currency: string",
        calculate_currency_exchange,
    );

    // A local HTTP endpoint: each request body goes to McpServer.handle with the two tools.
    let listener = TcpListener::bind("127.0.0.1:0")?;
    let port = listener.local_addr()?.port();
    let stop = AtomicBool::new(false);
    let outcome = std::thread::scope(|scope| {
        scope.spawn(|| {
            for stream in listener.incoming() {
                if stop.load(Ordering::SeqCst) {
                    break;
                }
                if let Ok(stream) = stream {
                    let _ = serve(stream, &server, [&stock_price, &exchange]);
                }
            }
        });
        let outcome = use_tools(port);
        stop.store(true, Ordering::SeqCst);
        let _ = TcpStream::connect(("127.0.0.1", port));
        outcome
    });
    server.close()?;
    outcome
}
