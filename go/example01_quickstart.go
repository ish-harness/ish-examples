package main

import (
	"context"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run01Quickstart() error {
	// 1. Define tools
	getWeather := hostTool("get_weather", "Get current weather conditions for a city.",
		map[string]any{"type": "object", "properties": map[string]any{"city": map[string]any{"type": "string"}}, "required": []string{"city"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Weather in %v: 72°F, Clear skies", args["city"]), nil
		})
	calculateTripCost := hostTool("calculate_trip_cost", "Calculate total estimated trip cost.",
		map[string]any{
			"type": "object",
			"properties": map[string]any{
				"days":        map[string]any{"type": "integer"},
				"hotel_rate":  map[string]any{"type": "number"},
				"flight_cost": map[string]any{"type": "number"},
			},
			"required": []string{"days", "hotel_rate", "flight_cost"},
		},
		func(args map[string]any) (any, error) {
			days := number(args["days"])
			total := days*number(args["hotel_rate"]) + number(args["flight_cost"])
			return fmt.Sprintf("Estimated trip cost for %d days: $%.2f", int(days), total), nil
		})

	// 2. A scripted host model answers offline: first it calls both tools, then it answers
	model := scripted(
		callsReply(
			call("call_1", "get_weather", map[string]any{"city": "Tokyo"}),
			call("call_2", "calculate_trip_cost", map[string]any{"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
		),
		reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
	)

	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	prompt := "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
	fmt.Println("=== Example 01: Quickstart ===")
	fmt.Println("Tools: get_weather, calculate_trip_cost")
	fmt.Printf("User: %s\n", prompt)
	request := ish.AgentRunRequest{
		AgentName:    ptr("travel_concierge"),
		SystemPrompt: ptr("You are a helpful travel planning assistant."),
		UserPrompt:   &prompt,
	}
	handlers := ish.AgentHandlers{Tools: []ish.HostTool{getWeather, calculateTripCost}, Model: model}
	result, err := client.AgentRun(context.Background(), request, handlers)
	if err != nil {
		return err
	}
	fmt.Printf("Assistant: %s\n", result.Content)
	fmt.Printf("Tool calls: %d\n", result.ToolCallsCount)
	return nil
}
