//! Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).
//!
//! Demonstrates:
//! - Memory with multi-scope isolation (user, agent, thread, global)
//! - Rust-backed scoped memories available for the lifetime of the object
//! - Autonomous LLM memory tools: persist_memory and recall_memory, added by Rust when the Memory is
//!   an Agent member, driven by a scripted host model
//! - AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
use std::error::Error;
use std::path::Path;

use ish_harness::types::{
    AgentsMdAppendPitfallRequest, MemoryGetRequest, MemoryStoreRequest, ModelResponse, ToolCall,
};
use ish_harness::{Agent, AgentsMd, AgentsMdOptions, Memory, MemoryOptions};
use serde_json::json;

use super::helpers::{object, scripted};

/// The memory tools Rust gives an agent that has the Memory as a member.
const MEMORY_TOOLS: [&str; 2] = ["recall_memory", "persist_memory"];

fn demo_scoped_memory() -> Result<(), Box<dyn Error>> {
    println!("=== Example 06: Scoped Memory & AGENTS.md ===");
    println!("PART 1: Rust-backed Scoped In-Memory Store");

    // Memory is process-local. Use a durable workflow or an application
    // storage layer when memories must survive process restarts.
    let store = Memory::new(MemoryOptions::new())?;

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
        store.store_with(key, content, MemoryStoreRequest::new().scope(scope))?;
    }
    println!("1. Stored memories in the Rust-backed scoped store.");

    // 2. Retrieve memories by key
    println!("2. Direct memory recall by key:");
    for key in ["user_name", "preferred_format"] {
        let value = store
            .get_with(key, MemoryGetRequest::new().scope("user"))?
            .unwrap_or_default();
        println!("   user:{key} -> '{value}'");
    }

    // 3. Substring search across all scopes
    println!("3. Substring search across all scopes:");
    for r in store.search("cluster")?.results {
        println!(
            "   Found [{}] {} = {}",
            r.scope.to_uppercase(),
            r.key,
            r.content
        );
    }

    // 4. The memory joins the agent as a member: Rust adds its instructions and tools
    println!("4. Attaching Rust-generated memory instructions and tools explicitly:");
    println!("   Agent tools: {}", MEMORY_TOOLS.join(", "));
    let prompt = "What is my preferred output format?";
    let agent = Agent::new()
        .name("memory_assistant")
        .instructions("You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.")
        .memory(&store)
        .model_handler(scripted([
            ModelResponse::new().tool_calls([
                ToolCall::new()
                    .id("call_1")
                    .name("recall_memory")
                    .arguments(object(json!({"query": "preferred_format", "scope": "user"}))),
                ToolCall::new()
                    .id("call_2")
                    .name("persist_memory")
                    .arguments(object(json!({"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}))),
            ]),
            ModelResponse::new()
                .content("Your preferred output format is bullet points with LaTeX math."),
        ]));
    println!("   User: {prompt}");
    let result = agent.run(prompt)?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);
    let persisted = store
        .get_with("last_question", MemoryGetRequest::new().scope("thread"))?
        .unwrap_or_default();
    println!("   Memory persisted by the agent: {persisted}");
    store.close()?;
    Ok(())
}

fn demo_agents_md(directory: &Path) -> Result<(), Box<dyn Error>> {
    println!("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

    let demo_agents_file = directory.join("AGENTS.md");

    // Write initial conventions
    std::fs::write(
        &demo_agents_file,
        "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n",
    )?;

    let repo_mem = AgentsMd::new(AgentsMdOptions::new().path(demo_agents_file.to_string_lossy().into_owned()))?;
    println!("1. Initial Loaded AGENTS.md:");
    println!("{}", repo_mem.load()?);

    // Record newly learned pitfall
    println!("2. Recording new pitfall observed during execution...");
    repo_mem.append_pitfall_with(
        "Never mutate shared dictionary in place during concurrent coroutines.",
        AgentsMdAppendPitfallRequest::new().context("Worker pool race condition"),
    )?;

    println!("3. Updated AGENTS.md with Pitfalls Section:");
    println!("{}", repo_mem.load()?);
    repo_mem.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let directory = std::env::temp_dir().join(format!(
        "ish-memory-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let outcome = demo_scoped_memory().and_then(|_| demo_agents_md(&directory));
    std::fs::remove_dir_all(&directory)?;
    outcome
}
