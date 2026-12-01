use std::error::Error;

use ish_harness::MemoryStore;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 06: Scoped Memory & AGENTS.md ===");

    let memory = MemoryStore::new();
    memory.store("global", "db_host", "10.0.4.21:5432 cluster primary");
    memory.store("user", "preferred_lang", "rust");

    if let Some(host) = memory.get("db_host", Some("global")) {
        println!("Retrieved global db_host: {host}");
    }

    let hits = memory.search("cluster", None);
    println!("Search hits for 'cluster': {}", hits.len());
    for entry in hits {
        println!(" - [{}] {}: {}", entry.scope, entry.key, entry.content);
    }
    Ok(())
}
