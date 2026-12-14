use std::error::Error;
use std::fs;
use std::io;
use std::path::Path;

use ish_harness::engine::memory_agent_tools;
use ish_harness::{Agent, AgentsMdMemory, MemoryStore};
use serde_json::json;

use super::helpers::{call, calls, reply, scripted};

async fn demo_scoped_memory() -> Result<(), Box<dyn Error>> {
    println!("=== Example 06: Scoped Memory & AGENTS.md ===");
    println!("PART 1: Rust-backed Scoped In-Memory Store");

    // MemoryStore is process-local. Use a separate durable workflow or
    // application storage layer when memories must survive process restarts.
    let store = MemoryStore::new();

    // 1. Store memories across different scopes
    store.store("user", "user_name", "Dr. Eleanor Vance");
    store.store("user", "preferred_format", "Bullet points with LaTeX math");
    store.store("global", "db_host", "prod-cluster.internal:5432");
    store.store("thread", "session_context", "Debugging memory leak in worker pool");
    println!("1. Stored memories in the Rust-backed scoped store.");

    // 2. Retrieve memories by key
    println!("2. Direct memory recall by key:");
    println!("   user:user_name -> '{}'", store.get("user_name", Some("user")).unwrap_or_default());
    println!("   user:preferred_format -> '{}'", store.get("preferred_format", Some("user")).unwrap_or_default());

    // 3. Substring search across all scopes
    println!("3. Substring search across all scopes:");
    for entry in store.search("cluster", None) {
        println!("   Found [{}] {} = {}", entry.scope.to_uppercase(), entry.key, entry.content);
    }

    // 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
    println!("4. Attaching Rust-generated memory instructions and tools explicitly:");
    let tools = memory_agent_tools(store.clone());
    let names: Vec<&str> = tools.iter().map(|item| item.name()).collect();
    println!("   Agent tools: {}", names.join(", "));
    let mut instructions =
        String::from("You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.");
    let memory_prompt = store.get_system_prompt_block();
    if !memory_prompt.is_empty() {
        instructions.push_str("\n\n");
        instructions.push_str(&memory_prompt);
    }
    let agent = Agent::builder(scripted(vec![
        calls(vec![
            call("call_1", "recall_memory", json!({"query": "preferred_format", "scope": "user"})),
            call(
                "call_2",
                "persist_memory",
                json!({"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
            ),
        ]),
        reply("Your preferred output format is bullet points with LaTeX math."),
    ]))
    .name("memory_assistant")
    .instructions(instructions)
    .tools(tools)
    .build()
    .map_err(io::Error::other)?;
    let prompt = "What is my preferred output format?";
    println!("   User: {prompt}");
    let result = agent.run(prompt).await.map_err(io::Error::other)?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);
    println!("   Memory persisted by the agent: {}", store.get("last_question", Some("thread")).unwrap_or_default());
    Ok(())
}

fn demo_agents_md(directory: &Path) -> Result<(), Box<dyn Error>> {
    println!("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

    let file = directory.join("AGENTS.md");
    // Write initial conventions
    fs::write(&file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")?;

    let repo_mem = AgentsMdMemory::new(&file.to_string_lossy());
    println!("1. Initial Loaded AGENTS.md:");
    println!("{}", repo_mem.load());

    // Record newly learned pitfall
    println!("2. Recording new pitfall observed during execution...");
    repo_mem.append_pitfall("Never mutate shared dictionary in place during concurrent coroutines.", "Worker pool race condition");

    println!("3. Updated AGENTS.md with Pitfalls Section:");
    println!("{}", repo_mem.load());
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(demo_scoped_memory())?;
    let directory = std::env::temp_dir().join(format!("ish-memory-demo-{}", std::process::id()));
    fs::create_dir_all(&directory)?;
    let outcome = demo_agents_md(&directory);
    let _ = fs::remove_dir_all(&directory);
    outcome
}
