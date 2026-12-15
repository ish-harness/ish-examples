//! Example 11: Sandboxed Workspace Editing.
//!
//! A coding agent reads the workspace guidelines, fixes a bug with the sandbox's
//! edit_file tool and verifies the result, driven by a scripted host model.
use std::error::Error;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ClientOptions, IshClient, Sandbox, SandboxCreateRequest,
    SandboxReadFileRequest, SandboxToolsRequest,
};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

fn demo(client: &IshClient, workspace: &std::path::Path) -> Result<(), Box<dyn Error>> {
    std::fs::write(
        workspace.join("AGENTS.md"),
        "# Coding Guidelines\nAlways verify bug fixes.\n",
    )?;
    std::fs::write(
        workspace.join("math.py"),
        "def add(a: int, b: int) -> int:\n    return a - b\n",
    )?;

    let sandbox = Sandbox::create(
        client,
        SandboxCreateRequest {
            root_dir: Some(workspace.to_string_lossy().into_owned()),
            ..Default::default()
        },
    )?;
    let read = |path: &str| -> Result<String, ish_harness::Error> {
        Ok(sandbox
            .read_file(SandboxReadFileRequest {
                path: Some(path.into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default())
    };
    println!("1. Workspace AGENTS.md:");
    println!("{}", read("AGENTS.md")?);
    println!("2. Original math.py:");
    println!("{}", read("math.py")?);

    println!("3. Agent fixing math.py with the sandbox tools");
    let request = AgentRunRequest {
        agent_name: Some("cli_coding_agent".into()),
        system_prompt: Some(
            "You are a coding agent. Follow the workspace guidelines and verify every fix.".into(),
        ),
        user_prompt: Some("Fix the bug in math.py.".into()),
        tools: sandbox.agent_tools(SandboxToolsRequest::default())?.tools,
        ..Default::default()
    };
    let handlers = AgentHandlers {
        model: Some(scripted(vec![
            calls(vec![call(
                "call_1",
                "read_file",
                json!({"path": "AGENTS.md"}),
            )]),
            calls(vec![call(
                "call_2",
                "edit_file",
                json!({"path": "math.py", "target": "return a - b", "replacement": "return a + b"}),
            )]),
            calls(vec![call(
                "call_3",
                "read_file",
                json!({"path": "math.py"}),
            )]),
            reply("Fixed add() in math.py and verified the change."),
        ])),
        ..Default::default()
    };
    let result = client.agent_run(request, handlers, None)?;
    println!("   Assistant: {}", result.content.unwrap_or_default());
    println!(
        "   Tool calls: {}",
        result.tool_calls_count.unwrap_or_default()
    );

    println!("4. Patched math.py:");
    println!("{}", read("math.py")?);
    // Release the native directory handle before the workspace is removed.
    sandbox.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 11: Sandboxed Workspace Editing ===");
    let client = IshClient::open(ClientOptions::default())?;
    let workspace = std::env::temp_dir().join(format!(
        "ish_rust_workspace_{}_{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&workspace)?;
    let outcome = demo(&client, &workspace.canonicalize()?);
    std::fs::remove_dir_all(&workspace)?;
    client.close()?;
    outcome
}
