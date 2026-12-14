use std::error::Error;
use std::fs;
use std::io;

use ish_harness::{Agent, LocalSandbox};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

pub fn run() -> Result<(), Box<dyn Error>> {
    let workspace = std::env::temp_dir().join(format!("ish_rust_workspace_{}", std::process::id()));
    fs::create_dir_all(&workspace)?;
    let outcome = demo(&workspace.canonicalize()?.to_string_lossy());
    let _ = fs::remove_dir_all(&workspace);
    outcome
}

fn demo(workspace: &str) -> Result<(), Box<dyn Error>> {
    println!("=== Example 11: Sandboxed Workspace Editing ===");
    fs::write(format!("{workspace}/AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n")?;
    fs::write(format!("{workspace}/math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n")?;

    let sandbox = LocalSandbox::new(workspace);
    let fail = |message: String| io::Error::other(message);
    println!("1. Workspace AGENTS.md:");
    println!("{}", sandbox.read_file("AGENTS.md", 1, 2000).map_err(fail)?);
    println!("2. Original math.py:");
    println!("{}", sandbox.read_file("math.py", 1, 2000).map_err(fail)?);

    println!("3. Agent fixing math.py with the sandbox tools");
    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        let agent = Agent::builder(scripted(vec![
            calls(vec![call("call_1", "read_file", json!({"path": "AGENTS.md"}))]),
            calls(vec![call(
                "call_2",
                "edit_file",
                json!({"path": "math.py", "target": "return a - b", "replacement": "return a + b"}),
            )]),
            calls(vec![call("call_3", "read_file", json!({"path": "math.py"}))]),
            reply("Fixed add() in math.py and verified the change."),
        ]))
        .name("cli_coding_agent")
        .instructions("You are a coding agent. Follow the workspace guidelines and verify every fix.")
        .tools(sandbox.agent_tools())
        .build()
        .map_err(io::Error::other)?;
        let result = agent.run("Fix the bug in math.py.").await.map_err(io::Error::other)?;
        println!("   Assistant: {}", result.content);
        println!("   Tool calls: {}", result.tool_calls_count);
        Ok::<(), Box<dyn Error>>(())
    })?;

    println!("4. Patched math.py:");
    println!("{}", sandbox.read_file("math.py", 1, 2000).map_err(io::Error::other)?);
    Ok(())
}
