mod examples;

use std::env;
use std::error::Error;
use std::process;

fn main() {
    let topic = env::args()
        .nth(1)
        .unwrap_or_else(|| "all".to_string())
        .to_lowercase();

    println!("==================================================================");
    println!("ISH Rust Core Examples Runner (Topic: {topic})");
    println!("==================================================================");

    let result: Result<(), Box<dyn Error>> = match topic.as_str() {
        "01" | "01_quickstart" | "quickstart" => examples::run_01_quickstart(),
        "02" | "02_workflows" | "workflows" => examples::run_02_workflows(),
        "03" | "03_skills" | "skills" => examples::run_03_skills(),
        "04" | "04_mcp" | "04_mcp_tools" | "mcp" => examples::run_04_mcp_tools(),
        "05" | "05_subagents" | "subagents" => examples::run_05_subagents(),
        "06" | "06_memory" | "memory" => examples::run_06_memory(),
        "07" | "07_sandbox" | "07_sandboxed_filesystem" | "sandbox" => {
            examples::run_07_sandboxed_filesystem()
        }
        "08" | "08_approval" | "08_approval_gates" | "approval" => examples::run_08_approval_gates(),
        "09" | "09_streaming" | "09_streaming_and_server" | "streaming" => {
            examples::run_09_streaming_and_server()
        }
        "10" | "10_interceptors" | "10_interceptors_and_guardrails" | "guardrails" => {
            examples::run_10_interceptors_and_guardrails()
        }
        "11" | "11_coding" | "11_cli_coding_agent" | "coding" => {
            examples::run_11_cli_coding_agent()
        }
        "all" => examples::run_all(),
        other => {
            eprintln!("Unknown topic '{other}'. Use 01..11 or all.");
            process::exit(1);
        }
    };

    if let Err(err) = result {
        eprintln!("Example error: {err}");
        process::exit(1);
    }
}
