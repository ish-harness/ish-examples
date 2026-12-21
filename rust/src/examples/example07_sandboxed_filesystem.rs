//! Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.
//!
//! Demonstrates:
//! - A bounded Sandbox that prevents path traversal attacks
//! - Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
//! - An agent with the Sandbox as a member, driving those tools through a scripted host model
//! - In-process mathematical and data-transformation evaluation (CodeEvaluator, static)
//! - Declarative permission rules (Permissions; allow/deny policies with glob matching)
use std::error::Error;

use ish_harness::types::{
    ModelResponse, PermissionRule, PermissionsCheckRequest, SandboxEditFileRequest,
    SandboxGlobRequest, SandboxLsRequest,
};
use ish_harness::{Agent, CodeEvaluator, Permissions, PermissionsOptions, Sandbox, SandboxOptions};
use serde_json::json;

use super::helpers::{scripted, tool_call};

/// The filesystem tools Rust gives an agent that has the Sandbox as a member.
const FS_TOOLS: [&str; 8] = [
    "read_file",
    "write_file",
    "edit_file",
    "delete",
    "ls",
    "glob",
    "grep",
    "execute",
];

fn main_demo(sandbox_dir: &std::path::Path) -> Result<(), Box<dyn Error>> {
    println!("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");

    // 1. Create the sandbox; an agent given it gets the filesystem tools
    let sandbox = Sandbox::new(SandboxOptions::new().root_dir(sandbox_dir.to_string_lossy().into_owned()))?;
    println!(
        "1. Loaded {} filesystem tools: {}",
        FS_TOOLS.len(),
        FS_TOOLS.join(", ")
    );

    // 2. Write and Read a file
    println!("2. Writing 'config.json' inside sandbox:");
    let written = sandbox.write_file(
        "config.json",
        r#"{"app": "ish-harness", "port": 8080, "debug": true}"#,
    )?;
    println!("   {written}");

    println!("3. Reading 'config.json':");
    println!("   {}", sandbox.read_file("config.json")?);

    // 4. Edit file using exact replacement
    println!("4. Editing 'config.json' (changing port to 9090):");
    let edited = sandbox.edit_file_with(
        "config.json",
        r#""port": 8080"#,
        SandboxEditFileRequest::new().replacement(r#""port": 9090"#),
    )?;
    println!("   {edited}");

    // 5. List directory contents
    println!("5. Listing directory:");
    println!(
        "   {}",
        sandbox.list_with(SandboxLsRequest::new().path("."))?
    );

    // 6. Pattern search with glob and grep
    println!("6. Searching for files with glob and grep:");
    println!(
        "   glob(*.json) -> {}",
        sandbox.glob_with(SandboxGlobRequest::new().pattern("*.json"))?
    );
    println!("   grep(9090) -> {}", sandbox.grep("9090")?);

    // 7. Path traversal is refused by the sandbox
    println!("7. Path traversal attempt on '../../etc/passwd':");
    match sandbox.read_file("../../etc/passwd") {
        Ok(_) => println!("   NOT BLOCKED"),
        Err(_) => println!("   Blocked: the sandbox refused a path outside its root."),
    }

    // 8. An agent drives the same tools through a scripted host model
    println!("8. Agent using the filesystem tools:");
    let agent = Agent::new()
        .name("file_assistant")
        .instructions("You manage files inside the sandbox.")
        .sandbox(&sandbox)
        .model_handler(scripted([
            tool_call(
                "call_1",
                "write_file",
                json!({"path": "notes.txt", "content": "Written by the agent."}),
            ),
            tool_call("call_2", "read_file", json!({"path": "notes.txt"})),
            ModelResponse::new().content("I saved and re-read notes.txt."),
        ]));
    let result = agent.run("Save a note and read it back.")?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);
    println!("   notes.txt -> {}", sandbox.read_file("notes.txt")?);

    // 9. In-process evaluation
    println!("9. In-process code evaluation with CodeEvaluator:");
    let evaluated = CodeEvaluator::eval("sum([x**2 for x in range(1, 11)])")?;
    println!("   eval('sum([x**2 for x in range(1, 11)])') -> {evaluated}");

    // 10. Declarative Permission Rules
    println!("10. Testing declarative permission enforcement:");
    let permissions = Permissions::new(PermissionsOptions::new().rules([
        PermissionRule::new()
            .paths([".env*", "secrets/**"])
            .operations(["*"])
            .mode("deny"),
        PermissionRule::new()
            .paths(["*.json"])
            .operations(["read", "write"])
            .mode("allow"),
    ]))?;
    let check = |path: &str| -> Result<bool, ish_harness::errors::Error> {
        Ok(permissions
            .check_with(path, PermissionsCheckRequest::new().operation("read"))?
            .allowed)
    };
    println!(
        "   Check read on 'config.json': allowed={}",
        check("config.json")?
    );
    println!(
        "   Check read on '.env.secret': allowed={}",
        check(".env.secret")?
    );
    permissions.close()?;

    // 11. Delete file
    println!("11. Deleting 'config.json' inside sandbox:");
    println!("   {}", sandbox.delete("config.json")?);
    sandbox.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let directory = std::env::temp_dir().join(format!(
        "ish-sandbox-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let outcome = main_demo(&directory.canonicalize()?);
    std::fs::remove_dir_all(&directory)?;
    outcome
}
