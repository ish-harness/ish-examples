use std::error::Error;

use ish_harness::subagents::prepare_task_prompt;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 05: Isolated Subagents & Fleet ===");

    let source_data = vec![
        ("macro".to_string(), "positive".to_string()),
        ("q3_margins".to_string(), "41.8% gross margin".to_string()),
    ];
    let prep = prepare_task_prompt(
        "Analyze Q3 hardware margins",
        &source_data,
        true,
        "Focus on quarter-over-quarter changes.",
    );
    println!(
        "Prepared Scoped Prompt:\n{}",
        prep["prompt"].as_str().unwrap_or_default()
    );
    println!("Context Keys Passed by Reference: {}", prep["context_keys"]);
    Ok(())
}
