//! Example 01: Quickstart.
//!
//! Two plain-function tools and an agent backed by a scripted host model, so it runs offline.
use std::error::Error;

use ish_harness::errors;
use ish_harness::types::{ModelResponse, ToolCall};
use ish_harness::{Agent, Cancellation, Tool};
use serde_json::json;

use super::helpers::{object, scripted, Args};

// 1. Define tools: plain functions of the arguments
fn get_weather(args: Args, _: Cancellation) -> Result<String, errors::Error> {
    Ok(format!(
        "Weather in {}: 72°F, Clear skies",
        args["city"].as_str().unwrap_or("")
    ))
}

fn calculate_trip_cost(args: Args, _: Cancellation) -> Result<String, errors::Error> {
    let days = args["days"].as_i64().unwrap_or(0);
    let total = days as f64 * args["hotel_rate"].as_f64().unwrap_or(0.0)
        + args["flight_cost"].as_f64().unwrap_or(0.0);
    Ok(format!("Estimated trip cost for {days} days: ${total:.2}"))
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let weather = Tool::new(
        "get_weather",
        "Get current weather conditions for a city.",
        "city: string",
        get_weather,
    );
    let trip_cost = Tool::new(
        "calculate_trip_cost",
        "Calculate total estimated trip cost.",
        "days: integer, hotel_rate: number, flight_cost: number",
        calculate_trip_cost,
    );

    // 2. A scripted host model: each call to the model returns the next reply
    let model = scripted([
        ModelResponse::new().tool_calls([
            ToolCall::new()
                .id("call_1")
                .name("get_weather")
                .arguments(object(json!({"city": "Tokyo"}))),
            ToolCall::new()
                .id("call_2")
                .name("calculate_trip_cost")
                .arguments(object(
                    json!({"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
                )),
        ]),
        ModelResponse::new()
            .content("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
    ]);

    let prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
    println!("=== Example 01: Quickstart ===");
    println!("Tools: get_weather, calculate_trip_cost");
    println!("User: {prompt}");

    // 3. The agent is a value: build it and run it
    let agent = Agent::new()
        .name("travel_concierge")
        .instructions("You are a helpful travel planning assistant.")
        .tools([&weather, &trip_cost])
        .model_handler(model);
    let result = agent.run(prompt)?;
    println!("Assistant: {}", result.content);
    println!("Tool calls: {}", result.tool_calls_count);
    Ok(())
}
