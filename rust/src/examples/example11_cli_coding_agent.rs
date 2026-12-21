//! Example 11: Sandboxed Workspace Editing.
//!
//! A coding agent with the workspace Sandbox as a member reads the workspace guidelines,
//! fixes a bug with the sandbox's edit_file tool and verifies the result, driven by a
//! scripted host model.
use std::error::Error;

use ish_harness::types::ModelResponse;
use ish_harness::{Agent, Sandbox, SandboxOptions};
use serde_json::json;

use super::helpers::{scripted, tool_call};

fn demo(workspace: &std::path::Path) -> Result<(), Box<dyn Error>> {
    std::fs::write(
        workspace.join("AGENTS.md"),
        "# Coding Guidelines\nAlways verify bug fixes.\n",
    )?;
    std::fs::write(
        workspace.join("math.py"),
        "def add(a: int, b: int) -> int:\n    return a - b\n",
    )?;

    let sandbox = Sandbox::new(SandboxOptions::new().root_dir(workspace.to_string_lossy().into_owned()))?;
    println!("1. Workspace AGENTS.md:");
    println!("{}", sandbox.read_file("AGENTS.md")?);
    println!("2. Original math.py:");
    println!("{}", sandbox.read_file("math.py")?);

    println!("3. Agent fixing math.py with the sandbox tools");
    let agent = Agent::new()
        .name("cli_coding_agent")
        .instructions(
            "You are a coding agent. Follow the workspace guidelines and verify every fix.",
        )
        .sandbox(&sandbox)
        .model_handler(scripted([
            tool_call("call_1", "read_file", json!({"path": "AGENTS.md"})),
            tool_call(
                "call_2",
                "edit_file",
                json!({"path": "math.py", "target": "return a - b", "replacement": "return a + b"}),
            ),
            tool_call("call_3", "read_file", json!({"path": "math.py"})),
            ModelResponse::new().content("Fixed add() in math.py and verified the change."),
        ]));
    let result = agent.run("Fix the bug in math.py.")?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);

    println!("4. Patched math.py:");
    println!("{}", sandbox.read_file("math.py")?);
    // Release the native directory handle before the workspace is removed.
    sandbox.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 11: Sandboxed Workspace Editing ===");
    let workspace = std::env::temp_dir().join(format!(
        "ish_rust_workspace_{}_{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&workspace)?;
    let outcome = demo(&workspace.canonicalize()?);
    std::fs::remove_dir_all(&workspace)?;
    outcome
}
