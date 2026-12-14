use std::error::Error;
use std::io;
use std::sync::Arc;

use ish_harness::Agent;
use serde_json::json;

use super::helpers::{call, calls, host_subagents, reply, scripted, FnTool};

pub fn run() -> Result<(), Box<dyn Error>> {
    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        // 1. Specialized tools for subagents
        let search_market_data = FnTool::new(
            "search_market_data",
            "Fetch recent trends for a market sector.",
            json!({"type": "object", "properties": {"sector": {"type": "string"}}, "required": ["sector"]}),
            |args| {
                Ok(format!(
                    "Sector {}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.",
                    args["sector"].as_str().unwrap_or_default()
                ))
            },
        );

        // 2. Worker Subagents
        let market_analyst = Arc::new(
            Agent::builder(scripted(vec![
                calls(vec![call("call_1", "search_market_data", json!({"sector": "Semiconductor"}))]),
                reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
            ]))
            .name("market_analyst")
            .instructions("You analyze market trends concisely in 2 sentences.")
            .tool(search_market_data)
            .build()
            .map_err(io::Error::other)?,
        );
        // The subagent runs its own agent and returns that run's content as the task result.
        let handle = tokio::runtime::Handle::current();
        let analyst = Arc::clone(&market_analyst);
        let task_tool = host_subagents(
            "lead_strategist",
            vec![(
                "market_analyst",
                "Analyzes market trends for a sector.",
                Box::new(move |prompt: &str| {
                    tokio::task::block_in_place(|| handle.block_on(analyst.run(prompt.to_string())))
                        .map(|result| result.content)
                }),
            )],
        )
        .map_err(io::Error::other)?;

        println!("=== Example 05: Isolated Subagents ===");
        // Lead agent has market_analyst as an isolated subagent primitive
        let lead = Agent::builder(scripted(vec![
            calls(vec![call(
                "call_1",
                "task",
                json!({"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."}),
            )]),
            reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
        ]))
        .name("lead_strategist")
        .instructions("You are a lead strategist. Delegate market research to your market_analyst subagent.")
        .tool(task_tool)
        .build()
        .map_err(io::Error::other)?;

        let prompt = "Give me an executive briefing on the Semiconductor market.";
        println!("User: {prompt}");
        let res = lead.run(prompt).await.map_err(io::Error::other)?;
        println!("Lead Strategist Response: {}", res.content);
        println!("Parent conversation history turns: {}", res.history.len());
        println!("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
        Ok(())
    })
}
