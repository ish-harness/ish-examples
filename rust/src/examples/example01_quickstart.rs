use std::error::Error;

use ish_harness::engine::context_agent_tools;
use ish_harness::ContextStore;
use serde_json::json;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 01: Quickstart & Context ===");

    let store = ContextStore::new();
    store.set(
        "mission_objective",
        json!("Evaluate Rust harness parity"),
        "host",
        "Set initial mission objective",
        None,
    );
    store.set(
        "status_flag",
        json!("active"),
        "host",
        "Set initial status flag",
        None,
    );

    println!("Context Entries:\n{}", store.list_formatted());

    let tools = context_agent_tools(store, "analyst");
    let names: Vec<String> = tools.iter().map(|tool| tool.name().to_string()).collect();
    println!("Registered Context Agent Tools ({}): {}", names.len(), names.join(" "));
    Ok(())
}
