use std::error::Error;
use std::io;

use ish_harness::Agent;
use serde_json::json;

use super::helpers::{call, calls, reply, scripted, FnTool};

pub fn run() -> Result<(), Box<dyn Error>> {
    // 1. Define tools
    let get_weather = FnTool::new(
        "get_weather",
        "Get current weather conditions for a city.",
        json!({"type": "object", "properties": {"city": {"type": "string"}}, "required": ["city"]}),
        |args| Ok(format!("Weather in {}: 72°F, Clear skies", args["city"].as_str().unwrap_or(""))),
    );
    let calculate_trip_cost = FnTool::new(
        "calculate_trip_cost",
        "Calculate total estimated trip cost.",
        json!({
            "type": "object",
            "properties": {"days": {"type": "integer"}, "hotel_rate": {"type": "number"}, "flight_cost": {"type": "number"}},
            "required": ["days", "hotel_rate", "flight_cost"]
        }),
        |args| {
            let days = args["days"].as_i64().unwrap_or(0);
            let total = days as f64 * args["hotel_rate"].as_f64().unwrap_or(0.0) + args["flight_cost"].as_f64().unwrap_or(0.0);
            Ok(format!("Estimated trip cost for {days} days: ${total:.2}"))
        },
    );

    // 2. A scripted model answers offline: first it calls both tools, then it answers
    let model = scripted(vec![
        calls(vec![
            call("call_1", "get_weather", json!({"city": "Tokyo"})),
            call("call_2", "calculate_trip_cost", json!({"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0})),
        ]),
        reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
    ]);

    // 3. Create the Agent
    let agent = Agent::builder(model)
        .name("travel_concierge")
        .instructions("You are a helpful travel planning assistant.")
        .tools([get_weather, calculate_trip_cost])
        .build()
        .map_err(io::Error::other)?;

    let prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
    println!("=== Example 01: Quickstart ===");
    println!("Tools: get_weather, calculate_trip_cost");
    println!("User: {prompt}");
    let runtime = tokio::runtime::Runtime::new()?;
    let result = runtime.block_on(agent.run(prompt)).map_err(io::Error::other)?;
    println!("Assistant: {}", result.content);
    println!("Tool calls: {}", result.tool_calls_count);
    Ok(())
}
