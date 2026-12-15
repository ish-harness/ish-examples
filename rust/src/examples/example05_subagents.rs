//! Example 05: Isolated Subagents.
//!
//! Demonstrates:
//! - A host subagent: the lead agent hands a task to a worker that runs its own agent
//!   (zero context pollution in the parent history)
//! - Scripted host models for both agents, so it runs offline
use std::error::Error;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ClientOptions, HostSubagent, HostSubagentDescriptor, IshClient,
    ToolHandler,
};
use serde_json::{json, Value};

use super::helpers::{call, calls, host_tool, reply, scripted};

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 05: Isolated Subagents ===");
    let client = IshClient::open(ClientOptions::default())?;

    // 1. Specialized tools for subagents
    let search_market_data = host_tool(
        "search_market_data",
        "Fetch recent trends for a market sector.",
        json!({"type": "object", "properties": {"sector": {"type": "string"}}, "required": ["sector"]}),
        |arguments| {
            format!(
                "Sector {}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.",
                arguments["sector"].as_str().unwrap_or("")
            )
        },
    );

    // 2. Worker subagent: its handler runs a separate agent with its own tools and model
    let worker_client = client.clone();
    let market_analyst = ToolHandler::blocking(move |_name, arguments, _cancel| {
        let worker = AgentRunRequest {
            agent_name: Some("market_analyst".into()),
            system_prompt: Some("You analyze market trends concisely in 2 sentences.".into()),
            user_prompt: Some(arguments["prompt"].as_str().unwrap_or("").into()),
            ..Default::default()
        };
        let worker_handlers = AgentHandlers {
            tools: vec![search_market_data.clone()],
            model: Some(scripted(vec![
                calls(vec![call(
                    "call_1",
                    "search_market_data",
                    json!({"sector": "Semiconductor"}),
                )]),
                reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
            ])),
            ..Default::default()
        };
        Ok(Value::String(
            worker_client
                .agent_run(worker, worker_handlers, None)?
                .content
                .unwrap_or_default(),
        ))
    });

    // 3. Lead agent has market_analyst as an isolated subagent primitive
    let prompt = "Give me an executive briefing on the Semiconductor market.";
    let lead = AgentRunRequest {
        agent_name: Some("lead_strategist".into()),
        system_prompt: Some(
            "You are a lead strategist. Delegate market research to your market_analyst subagent."
                .into(),
        ),
        user_prompt: Some(prompt.into()),
        ..Default::default()
    };
    let lead_handlers = AgentHandlers {
        host_subagents: vec![HostSubagent {
            descriptor: Some(HostSubagentDescriptor {
                name: Some("market_analyst".into()),
                description: Some("Analyzes market trends for a sector.".into()),
                ..Default::default()
            }),
            handler: Some(market_analyst),
        }],
        model: Some(scripted(vec![
            calls(vec![call(
                "call_2",
                "task",
                json!({"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."}),
            )]),
            reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
        ])),
        ..Default::default()
    };

    println!("User: {prompt}");
    let res = client.agent_run(lead, lead_handlers, None)?;
    println!(
        "Lead Strategist Response: {}",
        res.content.unwrap_or_default()
    );
    println!(
        "Parent conversation history turns: {}",
        res.history.unwrap_or_default().len()
    );
    println!("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    client.close()?;
    Ok(())
}
