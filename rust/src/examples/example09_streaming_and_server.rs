//! Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.
//!
//! Demonstrates:
//! - In-process real-time token and tool event streaming through an AgentStream (Agent::stream)
//! - Native HTTP & SSE API server (HttpServer over the Rust HTTP server, its handlers given as Tools)
//! - Making client requests to GET /health, POST /run, and GET /stream (SSE)
//! - A scripted host model, so it runs offline
use std::collections::HashMap;
use std::error::Error;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::sync::{Arc, Mutex};

use ish_harness::errors;
use ish_harness::types::ModelResponse;
use ish_harness::{Agent, AgentStream, Cancellation, HttpServer, HttpServerOptionsInit, Tool};
use serde_json::{json, Value};

use super::helpers::{canonical, scripted, tool_call, Args};

// 1. Custom tool (a stream and the HTTP server call blocking functions)
fn get_system_load(_: Args, _: Cancellation) -> Result<&'static str, errors::Error> {
    Ok("CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42")
}

/// The one agent of the example; its scripted model answers the stream, POST /run and GET /stream in turn.
fn agent(system_load: &Tool) -> Agent {
    Agent::new()
        .name("stream_demo_agent")
        .instructions("You are a real-time system monitoring assistant.")
        .tools([system_load])
        .model_handler(scripted([
            tool_call("call_1", "get_system_load", json!({})),
            ModelResponse::new().content("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
            ModelResponse::new().content("15 * 8 is 120."),
            ModelResponse::new().content("Bonjour !"),
        ]))
}

fn demo_in_process_streaming(agent: &Agent) -> Result<(), Box<dyn Error>> {
    println!("PART 1: In-Process Real-Time Event Streaming");

    let prompt = "Check current system load and summarize in 2 sentences.";
    println!("User: {prompt}");

    let mut token_count = 0;
    let stream = agent.stream(prompt)?;
    while let Some(event) = stream.next()? {
        match event.event_type.as_str() {
            "token" => {
                println!("   Event: token {}", event.data.as_str().unwrap_or(""));
                token_count += 1;
            }
            kind @ ("tool_start" | "tool_end") => {
                println!(
                    "   Event: {kind} {}",
                    event.data["name"].as_str().unwrap_or("")
                );
            }
            "done" => println!("   Event: done"),
            _ => {}
        }
    }
    stream.close()?;
    println!("   Streamed {token_count} token chunks.");
    Ok(())
}

/// One HTTP/1.0 exchange: the status code, the headers (lowercase names) and the decoded body.
/// The status code, the headers (lowercase names) and the body of an HTTP response.
type HttpResponse = (u16, HashMap<String, String>, String);

fn http(
    port: u16,
    method: &str,
    target: &str,
    body: Option<&str>,
) -> Result<HttpResponse, Box<dyn Error>> {
    let mut stream = TcpStream::connect(("127.0.0.1", port))?;
    stream.set_read_timeout(Some(std::time::Duration::from_secs(15)))?;
    let payload = body.unwrap_or("");
    let content = if body.is_some() {
        format!(
            "Content-Type: application/json\r\nContent-Length: {}\r\n",
            payload.len()
        )
    } else {
        String::new()
    };
    write!(
        stream,
        "{method} {target} HTTP/1.0\r\nHost: 127.0.0.1:{port}\r\n{content}\r\n{payload}"
    )?;
    let mut raw = Vec::new();
    stream.read_to_end(&mut raw)?;
    let text = String::from_utf8_lossy(&raw).into_owned();
    let (head, rest) = text
        .split_once("\r\n\r\n")
        .ok_or("malformed HTTP response")?;
    let mut lines = head.lines();
    let status: u16 = lines
        .next()
        .and_then(|line| line.split(' ').nth(1))
        .and_then(|code| code.parse().ok())
        .ok_or("malformed status line")?;
    let headers: HashMap<String, String> = lines
        .filter_map(|line| line.split_once(':'))
        .map(|(name, value)| (name.trim().to_lowercase(), value.trim().to_string()))
        .collect();
    let body = if headers
        .get("transfer-encoding")
        .is_some_and(|value| value.contains("chunked"))
    {
        let (mut decoded, mut remaining) = (String::new(), rest);
        while let Some((size, tail)) = remaining.split_once("\r\n") {
            let size = usize::from_str_radix(size.split(';').next().unwrap_or("0").trim(), 16)?;
            if size == 0 {
                break;
            }
            decoded.push_str(&tail[..size]);
            remaining = tail[size..].trim_start_matches("\r\n");
        }
        decoded
    } else {
        rest.to_string()
    };
    if status >= 400 {
        return Err(format!("HTTP {status} for {method} {target}").into());
    }
    Ok((status, headers, body))
}

fn demo_native_http_server(agent: Arc<Agent>) -> Result<(), Box<dyn Error>> {
    println!("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)");

    let streams: Arc<Mutex<HashMap<String, AgentStream>>> = Arc::default();
    let request_id = |arguments: &Args| {
        arguments
            .get("request_id")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string()
    };
    let prompt_of = |arguments: &Args| {
        arguments
            .get("prompt")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string()
    };

    // The server calls these tools by name: run answers POST /run, stream/stream_next/stream_close
    // feed GET /stream one event at a time.
    let run = {
        let agent = Arc::clone(&agent);
        Tool::new(
            "run",
            "Run the agent on a prompt.",
            "prompt: string",
            move |arguments: Args, _: Cancellation| {
                let result = agent.run(prompt_of(&arguments))?;
                Ok(json!({"content": result.content, "trace_id": result.trace_id}))
            },
        )
    };
    let stream_open = {
        let (agent, streams) = (Arc::clone(&agent), Arc::clone(&streams));
        Tool::new(
            "stream",
            "Start streaming the agent on a prompt.",
            "prompt: string, request_id: string",
            move |arguments: Args, _: Cancellation| {
                let stream = agent.stream(prompt_of(&arguments))?;
                streams
                    .lock()
                    .unwrap()
                    .insert(request_id(&arguments), stream);
                Ok(Value::Null)
            },
        )
    };
    let stream_next = {
        let streams = Arc::clone(&streams);
        Tool::new(
            "stream_next",
            "The next event of a stream.",
            "request_id: string",
            move |arguments: Args, _: Cancellation| {
                let event = match streams.lock().unwrap().get(&request_id(&arguments)) {
                    Some(stream) => stream.next()?,
                    None => None,
                };
                Ok(json!({"events": event.iter().collect::<Vec<_>>(), "done": event.is_none()}))
            },
        )
    };
    let stream_close = {
        let streams = Arc::clone(&streams);
        Tool::new(
            "stream_close",
            "Close a stream.",
            "request_id: string",
            move |arguments: Args, _: Cancellation| {
                let stream = streams.lock().unwrap().remove(&request_id(&arguments));
                if let Some(stream) = stream {
                    stream.close()?;
                }
                Ok(Value::Null)
            },
        )
    };

    let server = HttpServer::new(
        [&run, &stream_open, &stream_next, &stream_close],
        HttpServerOptionsInit::new().host("127.0.0.1").port(0),
    )?;
    let port = server.start()?.port.unwrap_or_default() as u16;

    let outcome = (|| -> Result<(), Box<dyn Error>> {
        // 1. Health check
        let (status, _, body) = http(port, "GET", "/health", None)?;
        println!(
            "1. GET /health -> Status {status}: {}",
            canonical(&serde_json::from_str(&body)?)
        );

        // 2. Synchronous run endpoint
        let (status, _, body) = http(
            port,
            "POST",
            "/run",
            Some(&json!({"prompt": "What is 15 * 8?"}).to_string()),
        )?;
        let run_data: Value = serde_json::from_str(&body)?;
        println!("2. POST /run -> Status {status}");
        println!("   Output: {}", run_data["content"].as_str().unwrap_or(""));
        println!(
            "   Trace recorded: {}",
            run_data["trace_id"]
                .as_str()
                .is_some_and(|id| !id.is_empty())
        );

        // 3. Server-Sent Events (SSE) streaming endpoint
        let (status, headers, body) =
            http(port, "GET", "/stream?prompt=Say+hello+in+French", None)?;
        let content_type = headers
            .get("content-type")
            .and_then(|value| value.split(';').next())
            .unwrap_or("");
        println!("3. GET /stream (Server-Sent Events) -> Status {status} ({content_type})");
        let (mut events, mut token_text) = (Vec::<String>::new(), String::new());
        for line in body.lines() {
            if let Some(name) = line.strip_prefix("event:") {
                events.push(name.trim().to_string());
            } else if let (Some(data), Some("token")) = (
                line.strip_prefix("data:"),
                events.last().map(String::as_str),
            ) {
                token_text = serde_json::from_str::<Value>(data)?["data"]
                    .as_str()
                    .unwrap_or("")
                    .to_string();
            }
        }
        println!("   SSE events: {}", events.join(", "));
        println!("   SSE token data: {token_text}");
        Ok(())
    })();
    server.stop()?;
    server.close()?;
    outcome
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 09: Streaming & HTTP/SSE Server ===");
    let system_load = Tool::new(
        "get_system_load",
        "Check current system CPU and memory load.",
        "",
        get_system_load,
    );
    let agent = Arc::new(agent(&system_load));
    demo_in_process_streaming(&agent)?;
    demo_native_http_server(agent)
}
