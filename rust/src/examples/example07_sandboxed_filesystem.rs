//! Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.
//!
//! Demonstrates:
//! - A bounded Sandbox that prevents path traversal attacks
//! - Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
//! - An agent that drives those tools through a scripted host model
//! - In-process mathematical and data-transformation evaluation (CodeEvaluator)
//! - Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
use std::error::Error;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ClientOptions, CodeEvaluator, IshClient, PermissionRule,
    PermissionsCheckRequest, PermissionsCreateRequest, PermissionsManager, Sandbox,
    SandboxCreateRequest, SandboxDeleteRequest, SandboxEditFileRequest,
    SandboxEvalExpressionRequest, SandboxGlobRequest, SandboxGrepRequest, SandboxLsRequest,
    SandboxReadFileRequest, SandboxToolsRequest, SandboxWriteFileRequest,
};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

fn main_demo(sandbox_dir: &std::path::Path) -> Result<(), Box<dyn Error>> {
    println!("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
    let client = IshClient::open(ClientOptions::default())?;

    // 1. Create the sandbox and retrieve its tools
    let sandbox = Sandbox::create(
        &client,
        SandboxCreateRequest {
            root_dir: Some(sandbox_dir.to_string_lossy().into_owned()),
            ..Default::default()
        },
    )?;
    let fs_tools = sandbox
        .agent_tools(SandboxToolsRequest::default())?
        .tools
        .unwrap_or_default();
    let names: Vec<&str> = fs_tools
        .iter()
        .filter_map(|tool| tool.name.as_deref())
        .collect();
    println!(
        "1. Loaded {} filesystem tools: {}",
        fs_tools.len(),
        names.join(", ")
    );
    let read = |path: &str| -> Result<String, ish_harness::Error> {
        Ok(sandbox
            .read_file(SandboxReadFileRequest {
                path: Some(path.into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default())
    };

    // 2. Write and Read a file
    println!("2. Writing 'config.json' inside sandbox:");
    let written = sandbox.write_file(SandboxWriteFileRequest {
        path: Some("config.json".into()),
        content: Some(r#"{"app": "ish-harness", "port": 8080, "debug": true}"#.into()),
        ..Default::default()
    })?;
    println!("   {}", written.output.unwrap_or_default());

    println!("3. Reading 'config.json':");
    println!("   {}", read("config.json")?);

    // 4. Edit file using exact replacement
    println!("4. Editing 'config.json' (changing port to 9090):");
    let edited = sandbox.edit_file(SandboxEditFileRequest {
        path: Some("config.json".into()),
        target: Some(r#""port": 8080"#.into()),
        replacement: Some(r#""port": 9090"#.into()),
        ..Default::default()
    })?;
    println!("   {}", edited.output.unwrap_or_default());

    // 5. List directory contents
    println!("5. Listing directory:");
    println!(
        "   {}",
        sandbox
            .list(SandboxLsRequest {
                path: Some(".".into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default()
    );

    // 6. Pattern search with glob and grep
    println!("6. Searching for files with glob and grep:");
    println!(
        "   glob(*.json) -> {}",
        sandbox
            .glob(SandboxGlobRequest {
                pattern: Some("*.json".into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default()
    );
    println!(
        "   grep(9090) -> {}",
        sandbox
            .grep(SandboxGrepRequest {
                query: Some("9090".into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default()
    );

    // 7. Path traversal is refused by the sandbox
    println!("7. Path traversal attempt on '../../etc/passwd':");
    match read("../../etc/passwd") {
        Ok(_) => println!("   NOT BLOCKED"),
        Err(_) => println!("   Blocked: the sandbox refused a path outside its root."),
    }

    // 8. An agent drives the same tools through a scripted host model
    println!("8. Agent using the filesystem tools:");
    let request = AgentRunRequest {
        agent_name: Some("file_assistant".into()),
        system_prompt: Some("You manage files inside the sandbox.".into()),
        user_prompt: Some("Save a note and read it back.".into()),
        tools: Some(fs_tools),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        model: Some(scripted(vec![
            calls(vec![call(
                "call_1",
                "write_file",
                json!({"path": "notes.txt", "content": "Written by the agent."}),
            )]),
            calls(vec![call(
                "call_2",
                "read_file",
                json!({"path": "notes.txt"}),
            )]),
            reply("I saved and re-read notes.txt."),
        ])),
        ..Default::default()
    };
    let result = client.agent_run(request, handlers, None)?;
    println!("   Assistant: {}", result.content.unwrap_or_default());
    println!(
        "   Tool calls: {}",
        result.tool_calls_count.unwrap_or_default()
    );
    println!("   notes.txt -> {}", read("notes.txt")?);

    // 9. In-process evaluation
    println!("9. In-process code evaluation with CodeEvaluator:");
    let evaluator = CodeEvaluator::new(&client);
    let evaluated = evaluator.eval_code(SandboxEvalExpressionRequest {
        code: Some("sum([x**2 for x in range(1, 11)])".into()),
    })?;
    evaluator.close()?;
    println!(
        "   eval('sum([x**2 for x in range(1, 11)])') -> {}",
        evaluated.output.unwrap_or_default()
    );

    // 10. Declarative Permission Rules
    println!("10. Testing declarative permission enforcement:");
    let permissions = PermissionsManager::create(
        &client,
        PermissionsCreateRequest {
            rules: Some(vec![
                PermissionRule {
                    paths: Some(vec![".env*".into(), "secrets/**".into()]),
                    operations: Some(vec!["*".into()]),
                    mode: Some("deny".into()),
                },
                PermissionRule {
                    paths: Some(vec!["*.json".into()]),
                    operations: Some(vec!["read".into(), "write".into()]),
                    mode: Some("allow".into()),
                },
            ]),
            ..Default::default()
        },
    )?;
    let check = |path: &str| -> Result<bool, ish_harness::Error> {
        Ok(permissions
            .explain(PermissionsCheckRequest {
                operation: Some("read".into()),
                path: Some(path.into()),
                ..Default::default()
            })?
            .allowed
            .unwrap_or(false))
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
    println!(
        "   {}",
        sandbox
            .delete(SandboxDeleteRequest {
                path: Some("config.json".into()),
                ..Default::default()
            })?
            .output
            .unwrap_or_default()
    );
    sandbox.close()?;
    client.close()?;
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
