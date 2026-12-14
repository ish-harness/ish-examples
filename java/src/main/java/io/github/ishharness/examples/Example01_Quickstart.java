package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.IshClient;
import java.util.List;
import java.util.Map;

public final class Example01_Quickstart {
    public static void main(String[] args) {
        // 1. Define tools
        IshClient.Tool getWeather = tool("get_weather", "Get current weather conditions for a city.",
            "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}",
            arguments -> "Weather in " + arguments.get("city").asText() + ": 72°F, Clear skies");
        IshClient.Tool calculateTripCost = tool("calculate_trip_cost", "Calculate total estimated trip cost.",
            "{\"type\":\"object\",\"properties\":{\"days\":{\"type\":\"integer\"},\"hotel_rate\":{\"type\":\"number\"},\"flight_cost\":{\"type\":\"number\"}},"
                + "\"required\":[\"days\",\"hotel_rate\",\"flight_cost\"]}",
            arguments -> {
                int days = arguments.get("days").asInt();
                double total = days * arguments.get("hotel_rate").asDouble() + arguments.get("flight_cost").asDouble();
                return String.format("Estimated trip cost for %d days: $%.2f", days, total);
            });

        // 2. A scripted host model answers offline: first it calls both tools, then it answers
        var model = scripted(
            calls(
                call("call_1", "get_weather", Map.of("city", "Tokyo")),
                call("call_2", "calculate_trip_cost", Map.of("days", 5, "hotel_rate", 150.0, "flight_cost", 900.0))),
            reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."));

        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            // 3. Create the Agent
            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("travel_concierge")
                .instructions("You are a helpful travel planning assistant.").build())
                .modelProvider(model).tools(List.of(getWeather, calculateTripCost)));

            String prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
            System.out.println("=== Example 01: Quickstart ===");
            System.out.println("Tools: get_weather, calculate_trip_cost");
            System.out.println("User: " + prompt);
            JsonNode result = agent.run(prompt);
            System.out.println("Assistant: " + result.get("content").asText());
            System.out.println("Tool calls: " + result.get("tool_calls_count").asLong());
        }
    }
}
