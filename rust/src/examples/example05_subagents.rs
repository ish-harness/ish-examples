//! Example 05: Isolated Subagents.
//!
//! Demonstrates:
//! - A subagent: the lead agent hands a task to a worker function that runs its own agent
//!   (zero context pollution in the parent history)
//! - Scripted host models for both agents, so it runs offline
use std::error::Error;

use ish_harness::errors;
use ish_harness::types::ModelResponse;
use ish_harness::{Agent, Cancellation, Subagent, Tool};
use serde_json::json;

use super::helpers::{scripted, tool_call, Args};

// 1. Specialized tool for the subagent
fn search_market_data(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    Ok(format!(
        "Sector {}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.",
        arguments["sector"].as_str().unwrap_or("")
    ))
}

// 2. Worker subagent: a plain function that runs a separate agent with its own tools and model
fn market_analyst(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    let search = Tool::new(
        "search_market_data",
        "Fetch recent trends for a market sector.",
        "sector: string",
        search_market_data,
    );
    let worker = Agent::new()
        .name("market_analyst")
        .instructions("You analyze market trends concisely in 2 sentences.")
        .tools([&search])
        .model_handler(scripted([
            tool_call(
                "call_1",
                "search_market_data",
                json!({"sector": "Semiconductor"}),
            ),
            ModelResponse::new().content(
                "Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver.",
            ),
        ]));
    Ok(worker
        .run(arguments["prompt"].as_str().unwrap_or(""))?
        .content)
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 05: Isolated Subagents ===");

    // 3. Lead agent has market_analyst as an isolated subagent primitive
    let prompt = "Give me an executive briefing on the Semiconductor market.";
    let lead = Agent::new()
        .name("lead_strategist")
        .instructions(
            "You are a lead strategist. Delegate market research to your market_analyst subagent.",
        )
        .subagents([Subagent::new(
            "market_analyst",
            "Analyzes market trends for a sector.",
            market_analyst,
        )])
        .model_handler(scripted([
            tool_call("call_2", "task", json!({"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})),
            ModelResponse::new().content(
                "Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure.",
            ),
        ]));

    println!("User: {prompt}");
    let res = lead.run(prompt)?;
    println!("Lead Strategist Response: {}", res.content);
    println!("Parent conversation history turns: {}", res.history.len());
    println!("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    Ok(())
}
