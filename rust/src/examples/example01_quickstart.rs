use std::error::Error;

use ish_harness::{AgentHandlers, AgentRunRequest, ClientOptions, IshClient};
use serde_json::json;

use super::helpers::{call, calls, host_tool, reply, scripted};

pub fn run() -> Result<(), Box<dyn Error>> {
    // 1. Define tools
    let get_weather = host_tool(
        "get_weather",
        "Get current weather conditions for a city.",
        json!({"type": "object", "properties": {"city": {"type": "string"}}, "required": ["city"]}),
        |args| {
            format!(
                "Weather in {}: 72°F, Clear skies",
                args["city"].as_str().unwrap_or("")
            )
        },
    );
    let calculate_trip_cost = host_tool(
        "calculate_trip_cost",
        "Calculate total estimated trip cost.",
        json!({
            "type": "object",
            "properties": {"days": {"type": "integer"}, "hotel_rate": {"type": "number"}, "flight_cost": {"type": "number"}},
            "required": ["days", "hotel_rate", "flight_cost"]
        }),
        |args| {
            let days = args["days"].as_i64().unwrap_or(0);
            let total = days as f64 * args["hotel_rate"].as_f64().unwrap_or(0.0)
                + args["flight_cost"].as_f64().unwrap_or(0.0);
            format!("Estimated trip cost for {days} days: ${total:.2}")
        },
    );

    // 2. A scripted host model: each call to the model returns the next reply
    let model = scripted(vec![
        calls(vec![
            call("call_1", "get_weather", json!({"city": "Tokyo"})),
            call(
                "call_2",
                "calculate_trip_cost",
                json!({"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
            ),
        ]),
        reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
    ]);

    let prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
    println!("=== Example 01: Quickstart ===");
    println!("Tools: get_weather, calculate_trip_cost");
    println!("User: {prompt}");

    // 3. Open the client, run the agent, close the client
    let client = IshClient::open(ClientOptions::default())?;
    let request = AgentRunRequest {
        agent_name: Some("travel_concierge".into()),
        system_prompt: Some("You are a helpful travel planning assistant.".into()),
        user_prompt: Some(prompt.into()),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        tools: vec![get_weather, calculate_trip_cost],
        model: Some(model),
        ..Default::default()
    };
    let result = client.agent_run(request, handlers, None);
    client.close()?;
    let result = result?;
    println!("Assistant: {}", result.content.unwrap_or_default());
    println!(
        "Tool calls: {}",
        result.tool_calls_count.unwrap_or_default()
    );
    Ok(())
}
