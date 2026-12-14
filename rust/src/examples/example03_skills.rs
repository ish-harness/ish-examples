use std::error::Error;
use std::io;

use ish_harness::skills::{list_skill_subdir_files, read_skill_reference};
use ish_harness::{Agent, MemoryStore, SkillCatalog};
use serde_json::json;

use super::helpers::{call, calls, host_subagents, reply, scripted, FnTool};
use crate::examples::resolve_skills_dir;

fn preview(text: &str, n: usize) -> String {
    text.chars().take(n).collect()
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 03: Progressive Skills ===");
    let registry = SkillCatalog::new();
    let memory = MemoryStore::new();

    // 1. Discover skills adhering to agentskills.io from disk
    let skills_dir = resolve_skills_dir().ok_or_else(|| io::Error::other("python/skills directory not found"))?;
    registry.add_search_path(&skills_dir.to_string_lossy());
    let loaded = registry.list();
    println!("1. Discovered {} skills:", loaded.len());
    for (name, description) in &loaded {
        println!("   - {name}: {description}");
    }

    // 2. Level 1 Progressive Disclosure: Render system prompt catalog
    println!("2. Level 1 catalog prompt:");
    println!("{}", registry.get_catalog_prompt(50));

    // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    let review_dir = skills_dir.join("code-review");
    let review_content = registry.get("code-review").ok_or_else(|| io::Error::other("code-review skill missing"))?;
    println!("3. Level 2 instructions preview for code-review:");
    println!("{}", preview(&review_content, 160));

    // 4. Level 3 Progressive Disclosure: References & Script Resources
    let refs = list_skill_subdir_files(&review_dir.to_string_lossy(), "references");
    println!("4. Level 3 references for code-review: {}", json!(refs));
    let checklist = read_skill_reference(&review_dir.to_string_lossy(), "code-review", &refs[0]).map_err(|(code, message)| io::Error::other(format!("{code}: {message}")))?;
    println!("   {} preview:", refs[0]);
    println!("{}", preview(&checklist, 180));
    let scripts = list_skill_subdir_files(&skills_dir.join("data-analyst").to_string_lossy(), "scripts");
    println!("   Level 3 scripts for data-analyst: {}", json!(scripts));

    // 5. Compose the loaded skill with the shared Agent inputs
    let run_static_analysis = FnTool::new(
        "run_static_analysis",
        "Run AST analysis on source code.",
        json!({"type": "object", "properties": {"file_path": {"type": "string"}}, "required": ["file_path"]}),
        |args| Ok(format!("Static analysis for {}: 0 warnings, syntax valid.", args["file_path"].as_str().unwrap_or(""))),
    );
    let sec_analyst = host_subagents(
        "lead_reviewer",
        vec![(
            "security_analyst",
            "Autonomous subagent for deep security analysis.",
            Box::new(|_prompt: &str| Ok("Security audit pass: No injection or buffer vulnerabilities detected.".to_string())),
        )],
    )?;

    // MemoryStore remains a direct Rust-backed API. Attach it explicitly through the builder.
    memory.store("global", "review_policy", "All pull requests must verify security invariants.");
    let active_review = registry.activate("code-review", None).ok_or_else(|| io::Error::other("cannot activate code-review"))?;

    let agent = Agent::builder(scripted(vec![
        calls(vec![
            call("call_1", "run_static_analysis", json!({"file_path": "src/main.py"})),
            call("call_2", "task", json!({"subagent_name": "security_analyst", "prompt": "Audit src/main.py"})),
        ]),
        reply("Review complete: static analysis is clean and the security audit found no issues."),
    ]))
    .name("lead_reviewer")
    .instructions(active_review.content)
    .tools([run_static_analysis, sec_analyst])
    .memory(memory.clone())
    .build()
    .map_err(io::Error::other)?;

    println!("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
    let runtime = tokio::runtime::Runtime::new()?;
    let result = runtime
        .block_on(agent.run("Review src/main.py using the code-review skill."))
        .map_err(io::Error::other)?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);
    println!("   Memory lookup result: {}", memory.get("review_policy", None).unwrap_or_default());
    Ok(())
}
