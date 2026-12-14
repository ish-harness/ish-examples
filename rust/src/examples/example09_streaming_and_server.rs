use std::error::Error;
use std::io;
use std::sync::Arc;

use ish_harness::http_server::{format_stream_record, response_plan, response_text, stream_plan};
use ish_harness::Agent;
use serde_json::{json, Value};
use tokio::io::AsyncWriteExt;
use tokio::net::{TcpListener, TcpStream};

use super::helpers::{call, calls, canonical, http_get, http_post, read_http_request, reply, scripted, FnTool};

async fn demo_in_process_streaming(agent: &Agent) -> Result<(), Box<dyn Error>> {
    println!("PART 1: In-Process Real-Time Event Streaming");
    let prompt = "Check current system load and summarize in 2 sentences.";
    println!("User: {prompt}");

    let mut token_count = 0;
    let mut on_event = |event: ish_harness::StreamEvent| match event.event_type.as_str() {
        "token" => {
            println!("   Event: token {}", event.data.as_str().unwrap_or_default());
            token_count += 1;
        }
        "tool_start" | "tool_end" => println!("   Event: {} {}", event.event_type, event.data["name"].as_str().unwrap_or_default()),
        "done" => println!("   Event: done"),
        _ => {}
    };
    agent.stream(prompt, &mut on_event).await.map_err(io::Error::other)?;
    println!("   Streamed {token_count} token chunks.");
    Ok(())
}

/// One request of the agent HTTP server: Rust's shared plans and frames decide the status, headers and event frames.
async fn serve_connection(mut stream: TcpStream, agent: Arc<Agent>) -> Result<(), Box<dyn Error + Send + Sync>> {
    let Some(request) = read_http_request(&mut stream).await? else { return Ok(()) };
    let (path, query) = request.target.split_once('?').unwrap_or((&request.target, ""));
    match (request.method.as_str(), path) {
        ("GET", "/health") => {
            let plan = response_plan("health", &json!({}))?;
            stream.write_all(response_text(&plan).as_bytes()).await?;
        }
        ("POST", "/run") => {
            let prompt = serde_json::from_slice::<Value>(&request.body)?["prompt"].as_str().unwrap_or_default().to_string();
            let result = agent.run(prompt).await?;
            let plan = response_plan("ok", &json!({"data": serde_json::to_value(&result)?}))?;
            stream.write_all(response_text(&plan).as_bytes()).await?;
        }
        ("GET", "/stream") => {
            let prompt = query.split('&').find_map(|pair| pair.strip_prefix("prompt=")).unwrap_or_default().replace('+', " ");
            let plan = stream_plan("sse")?;
            let head = format!(
                "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nCache-Control: {}\r\nConnection: {}\r\n\r\n",
                plan["status"],
                plan["reason_phrase"].as_str().unwrap_or_default(),
                plan["content_type"].as_str().unwrap_or_default(),
                plan["cache_control"].as_str().unwrap_or_default(),
                plan["connection"].as_str().unwrap_or_default()
            );
            stream.write_all(head.as_bytes()).await?;
            let mut frames = Vec::new();
            let mut collect = |event: ish_harness::StreamEvent| {
                if let Ok(event) = serde_json::to_value(&event) {
                    if let Ok(frame) = format_stream_record("sse", None, Some("stream_event"), &event, None) {
                        frames.push(frame);
                    }
                }
            };
            agent.stream(prompt, &mut collect).await?;
            for frame in frames {
                stream.write_all(frame.as_bytes()).await?;
            }
        }
        _ => {
            let plan = response_plan("not_found", &json!({}))?;
            stream.write_all(response_text(&plan).as_bytes()).await?;
        }
    }
    stream.shutdown().await?;
    Ok(())
}

async fn demo_native_http_server(agent: Arc<Agent>) -> Result<(), Box<dyn Error>> {
    println!("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

    let listener = TcpListener::bind("127.0.0.1:0").await?;
    let port = listener.local_addr()?.port();
    let server = tokio::spawn({
        let agent = Arc::clone(&agent);
        async move {
            loop {
                let Ok((stream, _)) = listener.accept().await else { return };
                let _ = serve_connection(stream, Arc::clone(&agent)).await;
            }
        }
    });

    // 1. Health check
    let health = http_get(port, "/health").await?;
    println!("1. GET /health -> Status {}: {}", health.status, canonical(&serde_json::from_str::<Value>(&health.body)?));

    // 2. Synchronous run endpoint
    let run = http_post(port, "/run", r#"{"prompt":"What is 15 * 8?"}"#).await?;
    let run_data: Value = serde_json::from_str(&run.body)?;
    println!("2. POST /run -> Status {}", run.status);
    println!("   Output: {}", run_data["content"].as_str().unwrap_or_default());
    println!("   Trace recorded: {}", run_data["trace_id"].as_str().is_some_and(|id| !id.is_empty()));

    // 3. Server-Sent Events (SSE) streaming endpoint
    let sse = http_get(port, "/stream?prompt=Say+hello+in+French").await?;
    println!("3. GET /stream (Server-Sent Events) -> Status {} ({})", sse.status, sse.content_type);
    let mut events: Vec<String> = Vec::new();
    let mut token_text = String::new();
    for line in sse.body.lines() {
        if let Some(name) = line.strip_prefix("event:") {
            events.push(name.trim().to_string());
        } else if let Some(data) = line.strip_prefix("data:") {
            if events.last().is_some_and(|name| name == "token") {
                token_text = serde_json::from_str::<Value>(data)?["data"].as_str().unwrap_or_default().to_string();
            }
        }
    }
    println!("   SSE events: {}", events.join(", "));
    println!("   SSE token data: {token_text}");
    server.abort();
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        // 1. Custom tool
        let get_system_load = FnTool::new(
            "get_system_load",
            "Check current system CPU and memory load.",
            json!({"type": "object", "properties": {}}),
            |_| Ok("CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42".to_string()),
        );
        let agent = Arc::new(
            Agent::builder(scripted(vec![
                calls(vec![call("call_1", "get_system_load", json!({}))]),
                reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
                reply("15 * 8 is 120."),
                reply("Bonjour !"),
            ]))
            .name("stream_demo_agent")
            .instructions("You are a real-time system monitoring assistant.")
            .tool(get_system_load)
            .build()
            .map_err(io::Error::other)?,
        );

        println!("=== Example 09: Streaming & HTTP/SSE Server ===");
        demo_in_process_streaming(&agent).await?;
        demo_native_http_server(agent).await
    })
}
