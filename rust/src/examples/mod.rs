pub mod example01_quickstart;
pub mod example02_workflows;
pub mod example03_skills;
pub mod example04_mcp_tools;
pub mod example05_subagents;
pub mod example06_memory;
pub mod example07_sandboxed_filesystem;
pub mod example08_approval_gates;
pub mod example09_streaming_and_server;
pub mod example10_interceptors_and_guardrails;
pub mod example11_cli_coding_agent;
pub mod example12_sessions;
pub mod example13_container;
pub mod example14_postgres_sessions;
pub mod helpers;

use std::error::Error;
use std::path::PathBuf;

pub fn resolve_skills_dir() -> Option<PathBuf> {
    let mut dir = std::env::current_dir().ok()?;
    for _ in 0..6 {
        for rel in [
            "python/skills",
            "examples/python/skills",
            "ish-examples/python/skills",
        ] {
            let candidate = dir.join(rel);
            if candidate.is_dir() {
                return Some(candidate);
            }
        }
        if !dir.pop() {
            break;
        }
    }
    None
}

pub fn run_01_quickstart() -> Result<(), Box<dyn Error>> {
    example01_quickstart::run()
}
pub fn run_02_workflows() -> Result<(), Box<dyn Error>> {
    example02_workflows::run()
}
pub fn run_03_skills() -> Result<(), Box<dyn Error>> {
    example03_skills::run()
}
pub fn run_04_mcp_tools() -> Result<(), Box<dyn Error>> {
    example04_mcp_tools::run()
}
pub fn run_05_subagents() -> Result<(), Box<dyn Error>> {
    example05_subagents::run()
}
pub fn run_06_memory() -> Result<(), Box<dyn Error>> {
    example06_memory::run()
}
pub fn run_07_sandboxed_filesystem() -> Result<(), Box<dyn Error>> {
    example07_sandboxed_filesystem::run()
}
pub fn run_08_approval_gates() -> Result<(), Box<dyn Error>> {
    example08_approval_gates::run()
}
pub fn run_09_streaming_and_server() -> Result<(), Box<dyn Error>> {
    example09_streaming_and_server::run()
}
pub fn run_10_interceptors_and_guardrails() -> Result<(), Box<dyn Error>> {
    example10_interceptors_and_guardrails::run()
}
pub fn run_11_cli_coding_agent() -> Result<(), Box<dyn Error>> {
    example11_cli_coding_agent::run()
}

pub fn run_12_sessions() -> Result<(), Box<dyn Error>> { example12_sessions::run() }
pub fn run_13_container() -> Result<(), Box<dyn Error>> { example13_container::run() }
pub fn run_14_postgres_sessions() -> Result<(), Box<dyn Error>> { example14_postgres_sessions::run() }

type Step = fn() -> Result<(), Box<dyn Error>>;

pub fn run_all() -> Result<(), Box<dyn Error>> {
    let steps: [(&str, Step); 14] = [
        ("01_quickstart", run_01_quickstart),
        ("02_workflows", run_02_workflows),
        ("03_skills", run_03_skills),
        ("04_mcp_tools", run_04_mcp_tools),
        ("05_subagents", run_05_subagents),
        ("06_memory", run_06_memory),
        ("07_sandboxed_filesystem", run_07_sandboxed_filesystem),
        ("08_approval_gates", run_08_approval_gates),
        ("09_streaming_and_server", run_09_streaming_and_server),
        (
            "10_interceptors_and_guardrails",
            run_10_interceptors_and_guardrails,
        ),
        ("11_cli_coding_agent", run_11_cli_coding_agent),
        ("12_sessions", run_12_sessions),
        ("13_container", run_13_container),
        ("14_postgres_sessions", run_14_postgres_sessions),
    ];
    for (name, func) in steps {
        println!("\n--- Running {name} ---");
        func()?;
    }
    Ok(())
}
