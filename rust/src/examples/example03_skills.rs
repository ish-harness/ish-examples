//! Example 03: Progressive Disclosure Skills (agentskills.io Specification).
//!
//! Demonstrates:
//! - Discovery of skills in the agentskills.io format
//! - Level 1: System prompt catalog with name and description
//! - Level 2: On-demand instruction inspection through Rust SkillCatalog operations
//! - Level 3: Reference files and script resources listed by the Rust catalog
//! - Composing the loaded instructions with a host tool, a host subagent and scoped memory
//!   on an agent that runs offline against a scripted host model
use std::error::Error;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ClientOptions, HostSubagent, HostSubagentDescriptor, HostTool,
    IshClient, MemoryAgentToolsRequest, MemoryCreateRequest, MemoryGetRequest, MemoryPromptRequest,
    MemoryStore, MemoryStoreRequest, SkillCatalog, SkillsActivateRequest,
    SkillsAddSearchPathRequest, SkillsCreateRequest, SkillsGetRequest, SkillsListFilesRequest,
    SkillsListRequest, SkillsPromptRequest, SkillsReadReferenceRequest, ToolHandler,
};
use serde_json::{json, Value};

use super::helpers::{call, calls, descriptor, reply, scripted};
use super::resolve_skills_dir;

fn preview(text: &str, length: usize) -> String {
    text.chars().take(length).collect()
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 03: Progressive Skills ===");
    let client = IshClient::open(ClientOptions::default())?;

    // 1. Discover skills adhering to agentskills.io from disk
    let skills_dir = resolve_skills_dir().ok_or("the python/skills directory was not found")?;
    let registry = SkillCatalog::create(&client, SkillsCreateRequest::default())?;
    registry.add_search_path(SkillsAddSearchPathRequest {
        path: Some(skills_dir.to_string_lossy().into_owned()),
        ..Default::default()
    })?;

    let loaded = registry
        .list(SkillsListRequest::default())?
        .skills
        .unwrap_or_default();
    println!("1. Discovered {} skills:", loaded.len());
    for skill in &loaded {
        println!("   - {}: {}", skill[0], skill[1]);
    }

    // 2. Level 1 Progressive Disclosure: Render system prompt catalog
    println!("2. Level 1 catalog prompt:");
    println!(
        "{}",
        registry
            .get_catalog_prompt(SkillsPromptRequest::default())?
            .prompt
            .unwrap_or_default()
    );

    // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    let review_dir = skills_dir
        .join("code-review")
        .to_string_lossy()
        .into_owned();
    let review_content = registry
        .get(SkillsGetRequest {
            name: Some("code-review".into()),
            ..Default::default()
        })?
        .content
        .unwrap_or_default();
    println!("3. Level 2 instructions preview for code-review:");
    println!("{}", preview(&review_content, 160));

    // 4. Level 3 Progressive Disclosure: References & Script Resources
    let refs = registry
        .list_files(SkillsListFilesRequest {
            skill_dir: Some(review_dir.clone()),
            subdir: Some("references".into()),
        })?
        .files
        .unwrap_or_default();
    println!(
        "4. Level 3 references for code-review: {}",
        serde_json::to_string(&refs)?
    );
    let checklist = registry
        .read_reference(SkillsReadReferenceRequest {
            skill_dir: Some(review_dir),
            skill_name: Some("code-review".into()),
            relative_path: Some(refs[0].clone()),
        })?
        .content
        .unwrap_or_default();
    println!("   {} preview:", refs[0]);
    println!("{}", preview(&checklist, 180));
    let scripts = registry
        .list_files(SkillsListFilesRequest {
            skill_dir: Some(
                skills_dir
                    .join("data-analyst")
                    .to_string_lossy()
                    .into_owned(),
            ),
            subdir: Some("scripts".into()),
        })?
        .files
        .unwrap_or_default();
    println!(
        "   Level 3 scripts for data-analyst: {}",
        serde_json::to_string(&scripts)?
    );

    // 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
    let static_analysis = HostTool {
        descriptor: Some(descriptor(
            "run_static_analysis",
            "Run AST analysis on source code.",
            json!({"type": "object", "properties": {"file_path": {"type": "string"}}, "required": ["file_path"]}),
        )),
        handler: Some(ToolHandler::blocking(|_name, arguments, _cancel| {
            Ok(Value::String(format!(
                "Static analysis for {}: 0 warnings, syntax valid.",
                arguments["file_path"].as_str().unwrap_or("")
            )))
        })),
    };
    let sec_analyst = HostSubagent {
        descriptor: Some(HostSubagentDescriptor {
            name: Some("security_analyst".into()),
            description: Some("Autonomous subagent for deep security analysis.".into()),
            ..Default::default()
        }),
        handler: Some(ToolHandler::blocking(|_name, _arguments, _cancel| {
            Ok(Value::String(
                "Security audit pass: No injection or buffer vulnerabilities detected.".into(),
            ))
        })),
    };

    // MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
    let memory = MemoryStore::create(&client, MemoryCreateRequest::default())?;
    memory.store(MemoryStoreRequest {
        key: Some("review_policy".into()),
        content: Some("All pull requests must verify security invariants.".into()),
        ..Default::default()
    })?;
    let active_review = registry.activate(SkillsActivateRequest {
        name: Some("code-review".into()),
        ..Default::default()
    })?;
    let memory_prompt = memory
        .get_system_prompt_block(MemoryPromptRequest::default())?
        .prompt_block
        .unwrap_or_default();
    let instructions = [active_review.content.unwrap_or_default(), memory_prompt]
        .into_iter()
        .filter(|part| !part.is_empty())
        .collect::<Vec<_>>()
        .join("\n\n");
    let memory_tools = memory
        .agent_tools(MemoryAgentToolsRequest::default())?
        .tools
        .unwrap_or_default();

    let model = scripted(vec![
        calls(vec![
            call(
                "call_1",
                "run_static_analysis",
                json!({"file_path": "src/main.py"}),
            ),
            call(
                "call_2",
                "task",
                json!({"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
            ),
        ]),
        reply("Review complete: static analysis is clean and the security audit found no issues."),
    ]);

    let request = AgentRunRequest {
        agent_name: Some("lead_reviewer".into()),
        system_prompt: Some(instructions),
        user_prompt: Some("Review src/main.py using the code-review skill.".into()),
        tools: Some(memory_tools),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        tools: vec![static_analysis],
        host_subagents: vec![sec_analyst],
        model: Some(model),
        ..Default::default()
    };

    println!(
        "5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory"
    );
    let result = client.agent_run(request, handlers, None)?;
    println!("   Assistant: {}", result.content.unwrap_or_default());
    println!(
        "   Tool calls: {}",
        result.tool_calls_count.unwrap_or_default()
    );
    let recalled = memory
        .get(MemoryGetRequest {
            key: Some("review_policy".into()),
            ..Default::default()
        })?
        .value
        .unwrap_or_default();
    println!("   Memory lookup result: {recalled}");

    memory.close()?;
    registry.close()?;
    client.close()?;
    Ok(())
}
