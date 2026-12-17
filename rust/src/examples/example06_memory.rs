//! Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).
//!
//! Demonstrates:
//! - MemoryStore with multi-scope isolation (user, agent, thread, global)
//! - Rust-backed scoped memories available for the lifetime of the store
//! - Autonomous LLM memory tools: persist_memory and recall_memory, driven by a scripted host model
//! - AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
use std::error::Error;
use std::path::Path;

use ish_harness::{
    AgentHandlers, AgentRunRequest, AgentsMdAppendPitfallRequest, AgentsMdCreateRequest,
    AgentsMdLoadRequest, AgentsMdMemory, ClientOptions, IshClient, MemoryAgentToolsRequest,
    MemoryCreateRequest, MemoryGetRequest, MemoryPromptRequest, MemorySearchRequest, MemoryStore,
    MemoryStoreRequest,
};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

fn demo_scoped_memory(client: &IshClient) -> Result<(), Box<dyn Error>> {
    println!("=== Example 06: Scoped Memory & AGENTS.md ===");
    println!("PART 1: Rust-backed Scoped In-Memory Store");

    // MemoryStore is process-local. Use a separate durable workflow or
    // application storage layer when memories must survive process restarts.
    let store = MemoryStore::create(client, MemoryCreateRequest::default())?;

    // 1. Store memories across different scopes
    for (key, content, scope) in [
        ("user_name", "Dr. Eleanor Vance", "user"),
        ("preferred_format", "Bullet points with LaTeX math", "user"),
        ("db_host", "prod-cluster.internal:5432", "global"),
        (
            "session_context",
            "Debugging memory leak in worker pool",
            "thread",
        ),
    ] {
        store.store(MemoryStoreRequest {
            key: Some(key.into()),
            content: Some(content.into()),
            scope: Some(scope.into()),
            ..Default::default()
        })?;
    }
    println!("1. Stored memories in the Rust-backed scoped store.");

    // 2. Retrieve memories by key
    println!("2. Direct memory recall by key:");
    for key in ["user_name", "preferred_format"] {
        let value = store
            .get(MemoryGetRequest {
                key: Some(key.into()),
                scope: Some("user".into()),
                ..Default::default()
            })?
            .value
            .unwrap_or_default();
        println!("   user:{key} -> '{value}'");
    }

    // 3. Substring search across all scopes
    println!("3. Substring search across all scopes:");
    for r in store
        .search(MemorySearchRequest {
            query: Some("cluster".into()),
            ..Default::default()
        })?
        .results
        .unwrap_or_default()
    {
        println!(
            "   Found [{}] {} = {}",
            r.scope.unwrap_or_default().to_uppercase(),
            r.key.unwrap_or_default(),
            r.content.unwrap_or_default()
        );
    }

    // 4. Integrate memory through the request fields; a scripted model uses the memory tools
    println!("4. Attaching Rust-generated memory instructions and tools explicitly:");
    let tools = store
        .agent_tools(MemoryAgentToolsRequest::default())?
        .tools
        .unwrap_or_default();
    let names: Vec<&str> = tools
        .iter()
        .filter_map(|tool| tool.name.as_deref())
        .collect();
    println!("   Agent tools: {}", names.join(", "));
    let prompt_block = store
        .get_system_prompt_block(MemoryPromptRequest::default())?
        .prompt_block
        .unwrap_or_default();
    let prompt = "What is my preferred output format?";
    let system_prompt = [
        "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
        prompt_block.as_str(),
    ]
    .into_iter()
    .filter(|part| !part.is_empty())
    .collect::<Vec<_>>()
    .join("\n\n");
    let request = AgentRunRequest {
        agent_name: Some("memory_assistant".into()),
        system_prompt: Some(system_prompt),
        user_prompt: Some(prompt.into()),
        tools: Some(tools),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        model: Some(scripted(vec![
            calls(vec![
                call(
                    "call_1",
                    "recall_memory",
                    json!({"query": "preferred_format", "scope": "user"}),
                ),
                call(
                    "call_2",
                    "persist_memory",
                    json!({"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
                ),
            ]),
            reply("Your preferred output format is bullet points with LaTeX math."),
        ])),
        ..Default::default()
    };
    println!("   User: {prompt}");
    let result = client.agent_run(request, handlers, None)?;
    println!("   Assistant: {}", result.content.unwrap_or_default());
    println!(
        "   Tool calls: {}",
        result.tool_calls_count.unwrap_or_default()
    );
    let persisted = store
        .get(MemoryGetRequest {
            key: Some("last_question".into()),
            scope: Some("thread".into()),
            ..Default::default()
        })?
        .value
        .unwrap_or_default();
    println!("   Memory persisted by the agent: {persisted}");
    store.close()?;
    Ok(())
}

fn demo_agents_md(client: &IshClient, directory: &Path) -> Result<(), Box<dyn Error>> {
    println!("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

    let demo_agents_file = directory.join("AGENTS.md");

    // Write initial conventions
    std::fs::write(
        &demo_agents_file,
        "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n",
    )?;

    let repo_mem = AgentsMdMemory::create(
        client,
        AgentsMdCreateRequest {
            path: Some(demo_agents_file.to_string_lossy().into_owned()),
            ..Default::default()
        },
    )?;
    println!("1. Initial Loaded AGENTS.md:");
    println!(
        "{}",
        repo_mem
            .load(AgentsMdLoadRequest::default())?
            .content
            .unwrap_or_default()
    );

    // Record newly learned pitfall
    println!("2. Recording new pitfall observed during execution...");
    repo_mem.append_pitfall(AgentsMdAppendPitfallRequest {
        pitfall: Some(
            "Never mutate shared dictionary in place during concurrent coroutines.".into(),
        ),
        context: Some("Worker pool race condition".into()),
        ..Default::default()
    })?;

    println!("3. Updated AGENTS.md with Pitfalls Section:");
    println!(
        "{}",
        repo_mem
            .load(AgentsMdLoadRequest::default())?
            .content
            .unwrap_or_default()
    );
    repo_mem.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let client = IshClient::open(ClientOptions::default())?;
    let directory = std::env::temp_dir().join(format!(
        "ish-memory-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let outcome = demo_scoped_memory(&client).and_then(|_| demo_agents_md(&client, &directory));
    std::fs::remove_dir_all(&directory)?;
    client.close()?;
    outcome
}
