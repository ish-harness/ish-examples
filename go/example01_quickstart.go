// Example 01: an agent value with two plain-function tools, answered offline by a scripted host model.
package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run01Quickstart() {
	// 1. Define tools: plain functions, with the parameter short form Rust expands into JSON Schema
	getWeather := ish.Tool{Name: "get_weather", Description: "Get current weather conditions for a city.", Parameters: "city: string",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			return fmt.Sprintf("Weather in %v: 72°F, Clear skies", args["city"]), nil
		}}
	calculateTripCost := ish.Tool{Name: "calculate_trip_cost", Description: "Calculate total estimated trip cost.",
		Parameters: "days: integer, hotel_rate: number, flight_cost: number",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			days := number(args["days"])
			total := days*number(args["hotel_rate"]) + number(args["flight_cost"])
			return fmt.Sprintf("Estimated trip cost for %d days: $%.2f", int(days), total), nil
		}}

	// 2. The agent is a value. A scripted host model answers offline: first it calls both tools, then it answers
	agent := ish.Agent{
		Name:         new("travel_concierge"),
		Instructions: new("You are a helpful travel planning assistant."),
		Tools:        []ish.Tool{getWeather, calculateTripCost},
		ModelHandler: scripted(
			callsReply(
				call("call_1", "get_weather", map[string]any{"city": "Tokyo"}),
				call("call_2", "calculate_trip_cost", map[string]any{"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
			),
			reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
		),
	}

	prompt := "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
	fmt.Println("=== Example 01: Quickstart ===")
	fmt.Println("Tools: get_weather, calculate_trip_cost")
	fmt.Printf("User: %s\n", prompt)
	result := must(agent.Run(prompt))
	fmt.Printf("Assistant: %s\n", result.Content)
	fmt.Printf("Tool calls: %d\n", result.ToolCallsCount)
}
