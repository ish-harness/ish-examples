//! Example 03: Progressive Disclosure Skills (agentskills.io Specification).
//!
//! Demonstrates:
//! - Discovery of skills in the agentskills.io format
//! - Level 1: System prompt catalog with name and description
//! - Level 2: On-demand instruction inspection through the Rust-backed Skills catalog
//! - Level 3: Reference files and script resources listed by the Rust catalog
//! - Composing the loaded instructions with a tool, a subagent and scoped memory (Agent members)
//!   on an agent that runs offline against a scripted host model
use std::error::Error;

use ish_harness::types::{ModelResponse, SkillsListFilesRequest, ToolCall};
use ish_harness::{Agent, Cancellation, Memory, MemoryOptions, Skills, Subagent, Tool};
use serde_json::json;

use super::helpers::{object, scripted, Args};
use super::resolve_skills_dir;

fn preview(text: &str, length: usize) -> String {
    text.chars().take(length).collect()
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 03: Progressive Skills ===");

    // 1. Discover skills adhering to agentskills.io from disk
    let skills_dir = resolve_skills_dir().ok_or("the python/skills directory was not found")?;
    let registry = Skills::new()?;
    let skills_path = skills_dir.to_string_lossy().into_owned();
    registry.add_search_path(&skills_path)?;

    let loaded = registry.list()?.skills;
    println!("1. Discovered {} skills:", loaded.len());
    for skill in &loaded {
        println!("   - {}: {}", skill[0], skill[1]);
    }

    // 2. Level 1 Progressive Disclosure: Render system prompt catalog
    println!("2. Level 1 catalog prompt:");
    println!("{}", registry.prompt_text()?);

    // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    let review_dir = skills_dir
        .join("code-review")
        .to_string_lossy()
        .into_owned();
    let review_content = registry.get("code-review")?.content.unwrap_or_default();
    println!("3. Level 2 instructions preview for code-review:");
    println!("{}", preview(&review_content, 160));

    // 4. Level 3 Progressive Disclosure: References & Script Resources
    let refs = registry.files_with(
        &review_dir,
        SkillsListFilesRequest::new().subdir("references"),
    )?;
    println!(
        "4. Level 3 references for code-review: {}",
        serde_json::to_string(&refs)?
    );
    let first_ref = &refs[0];
    let checklist = registry.read_reference(&review_dir, "code-review", first_ref)?;
    println!("   {first_ref} preview:");
    println!("{}", preview(&checklist, 180));
    let analyst_dir = skills_dir
        .join("data-analyst")
        .to_string_lossy()
        .into_owned();
    let scripts = registry.files_with(
        &analyst_dir,
        SkillsListFilesRequest::new().subdir("scripts"),
    )?;
    println!(
        "   Level 3 scripts for data-analyst: {}",
        serde_json::to_string(&scripts)?
    );

    // 5. Compose the loaded skill with a tool, a subagent and scoped memory
    let static_analysis = Tool::new(
        "run_static_analysis",
        "Run AST analysis on source code.",
        "file_path: string",
        |arguments: Args, _: Cancellation| {
            Ok(format!(
                "Static analysis for {}: 0 warnings, syntax valid.",
                arguments["file_path"].as_str().unwrap_or("")
            ))
        },
    );
    let sec_analyst = Subagent::new(
        "security_analyst",
        "Autonomous subagent for deep security analysis.",
        |_: Args, _: Cancellation| {
            Ok("Security audit pass: No injection or buffer vulnerabilities detected.")
        },
    );

    // Memory is a Rust-backed object: as an Agent member, Rust adds its prompt block and tools to the run.
    let memory = Memory::new(MemoryOptions::new())?;
    memory.store(
        "review_policy",
        "All pull requests must verify security invariants.",
    )?;
    let active_review = registry.activate("code-review")?;

    let model = scripted([
        ModelResponse::new().tool_calls([
            ToolCall::new()
                .id("call_1")
                .name("run_static_analysis")
                .arguments(object(json!({"file_path": "src/main.py"}))),
            ToolCall::new().id("call_2").name("task").arguments(object(
                json!({"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
            )),
        ]),
        ModelResponse::new().content(
            "Review complete: static analysis is clean and the security audit found no issues.",
        ),
    ]);

    let agent = Agent::new()
        .name("lead_reviewer")
        .instructions(active_review.content)
        .tools([&static_analysis])
        .subagents([sec_analyst])
        .memory(&memory)
        .model_handler(model);

    println!(
        "5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory"
    );
    let result = agent.run("Review src/main.py using the code-review skill.")?;
    println!("   Assistant: {}", result.content);
    println!("   Tool calls: {}", result.tool_calls_count);
    let recalled = memory.get("review_policy")?.unwrap_or_default();
    println!("   Memory lookup result: {recalled}");

    memory.close()?;
    registry.close()?;
    Ok(())
}
