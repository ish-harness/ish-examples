use std::error::Error;
use std::io;

use ish_harness::mcp::{complete_tool_call, MCP_MODERN_VERSION};
use ish_harness::{mcp_client_request, mcp_client_result, mcp_client_tool_text};
use serde_json::json;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 04: Model Context Protocol (MCP) ===");

    let init_req = mcp_client_request(
        json!(1),
        "initialize",
        json!({"capabilities": {}}),
        MCP_MODERN_VERSION,
        "ish-rust-example",
        "0.1.0",
    );
    println!("MCP Initialize Request: {init_req}");

    let rpc_resp = complete_tool_call(
        json!(1),
        "Tax calculated: $12.38 (8.25% on $150.00)",
        false,
        true,
        "ish-example-server",
        "0.1.0",
    );
    println!("MCP Tool Call JSON-RPC Response: {rpc_resp}");

    let result = mcp_client_result(&rpc_resp).map_err(io::Error::other)?;
    let text = mcp_client_tool_text(&result);
    println!("Extracted Tool Result Text: {text}");
    Ok(())
}
