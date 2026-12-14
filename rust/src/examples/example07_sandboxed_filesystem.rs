use std::error::Error;
use std::fs;
use std::io;

use ish_harness::caps::safe_expression;
use ish_harness::{Agent, LocalSandbox, PermissionRule, PermissionsManager};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

pub fn run() -> Result<(), Box<dyn Error>> {
    let root = std::env::temp_dir().join(format!("ish-sandbox-demo-{}", std::process::id()));
    fs::create_dir_all(&root)?;
    let outcome = demo(&root.canonicalize()?.to_string_lossy());
    let _ = fs::remove_dir_all(&root);
    outcome
}

fn demo(root: &str) -> Result<(), Box<dyn Error>> {
    println!("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
    let sandbox = LocalSandbox::new(root);
    let fail = |message: String| io::Error::other(message);

    // 1. Instantiate the sandbox and retrieve its 8 tools
    let fs_tools = sandbox.agent_tools();
    let names: Vec<&str> = fs_tools.iter().map(|item| item.name()).collect();
    println!("1. Loaded {} filesystem tools: {}", fs_tools.len(), names.join(", "));

    // 2. Write and Read a file
    println!("2. Writing 'config.json' inside sandbox:");
    println!("   {}", sandbox.write_file("config.json", r#"{"app": "ish-harness", "port": 8080, "debug": true}"#).map_err(fail)?);

    println!("3. Reading 'config.json':");
    println!("   {}", sandbox.read_file("config.json", 1, 2000).map_err(fail)?);

    // 4. Edit file using exact replacement
    println!("4. Editing 'config.json' (changing port to 9090):");
    println!("   {}", sandbox.edit_file("config.json", r#""port": 8080"#, r#""port": 9090"#).map_err(fail)?);

    // 5. List directory contents
    println!("5. Listing directory:");
    println!("   {}", sandbox.ls(".").map_err(fail)?);

    // 6. Pattern search with glob and grep
    println!("6. Searching for files with glob and grep:");
    println!("   glob(*.json) -> {}", sandbox.glob("*.json", ".").map_err(fail)?);
    println!("   grep(9090) -> {}", sandbox.grep("9090", ".", true).map_err(fail)?);

    // 7. Path traversal is refused by the sandbox
    println!("7. Path traversal attempt on '../../etc/passwd':");
    match sandbox.read_file("../../etc/passwd", 1, 2000) {
        Ok(_) => println!("   NOT BLOCKED"),
        Err(_) => println!("   Blocked: the sandbox refused a path outside its root."),
    }

    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        // 8. An agent drives the same tools through a scripted host model
        println!("8. Agent using the filesystem tools:");
        let agent = Agent::builder(scripted(vec![
            calls(vec![call("call_1", "write_file", json!({"path": "notes.txt", "content": "Written by the agent."}))]),
            calls(vec![call("call_2", "read_file", json!({"path": "notes.txt"}))]),
            reply("I saved and re-read notes.txt."),
        ]))
        .name("file_assistant")
        .instructions("You manage files inside the sandbox.")
        .tools(fs_tools)
        .build()
        .map_err(io::Error::other)?;
        let result = agent.run("Save a note and read it back.").await.map_err(io::Error::other)?;
        println!("   Assistant: {}", result.content);
        println!("   Tool calls: {}", result.tool_calls_count);
        Ok::<(), Box<dyn Error>>(())
    })?;
    println!("   notes.txt -> {}", sandbox.read_file("notes.txt", 1, 2000).map_err(fail)?);

    // 9. In-process Python evaluation
    println!("9. In-process code evaluation with CodeEvaluator:");
    let expression = "sum([x**2 for x in range(1, 11)])";
    println!("   eval_code('{expression}') -> {}", safe_expression::evaluate(expression));

    // 10. Declarative Permission Rules
    println!("10. Testing declarative permission enforcement:");
    let permissions = PermissionsManager::new(
        vec![
            PermissionRule {
                paths: vec![".env*".into(), "secrets/**".into()],
                operations: vec!["*".into()],
                mode: "deny".into(),
            },
            PermissionRule {
                paths: vec!["*.json".into()],
                operations: vec!["read".into(), "write".into()],
                mode: "allow".into(),
            },
        ],
        "allow",
    );
    for path in ["config.json", ".env.secret"] {
        println!("   Check read on '{path}': allowed={}", permissions.check("read", path));
    }

    // 11. Delete file
    println!("11. Deleting 'config.json' inside sandbox:");
    println!("   {}", sandbox.delete("config.json", false).map_err(fail)?);
    Ok(())
}
