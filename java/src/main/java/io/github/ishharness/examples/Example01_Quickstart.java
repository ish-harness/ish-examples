package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Example 01: Quickstart.
 *
 * <ul>
 *   <li>Two tools, each a plain function with a name, a description and its parameters
 *   <li>One Agent value: no client to open, no request object to build
 *   <li>agent.run(prompt) answered by one typed AgentRunResponse
 *   <li>A scripted host model (the agent's model handler) that answers offline: first it calls both
 *       tools, then it answers
 * </ul>
 */
public final class Example01_Quickstart {
    // 1. Tools are plain functions of (arguments, cancellation)
    static Object getWeather(ObjectNode arguments, Cancellation cancellation) {
        return "Weather in " + arguments.get("city").asText() + ": 72°F, Clear skies";
    }

    static Object calculateTripCost(ObjectNode arguments, Cancellation cancellation) {
        int days = arguments.get("days").asInt();
        double total = days * arguments.get("hotel_rate").asDouble() + arguments.get("flight_cost").asDouble();
        return String.format(Locale.ROOT, "Estimated trip cost for %d days: $%.2f", days, total);
    }

    public static void main(String[] args) throws Exception {
        var getWeather = new Tool("get_weather", "Get current weather conditions for a city.", "city: string",
            Example01_Quickstart::getWeather);
        var calculateTripCost = new Tool("calculate_trip_cost", "Calculate total estimated trip cost.",
            "days: integer, hotel_rate: number, flight_cost: number", Example01_Quickstart::calculateTripCost);

        // 2. A scripted host model: each call to the model returns the next reply
        var model = scripted(
            calls(call("call_1", "get_weather", Map.of("city", "Tokyo")),
                call("call_2", "calculate_trip_cost", Map.of("days", 5, "hotel_rate", 150.0, "flight_cost", 900.0))),
            reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."));

        String prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
        System.out.println("=== Example 01: Quickstart ===");
        System.out.println("Tools: get_weather, calculate_trip_cost");
        System.out.println("User: " + prompt);

        // 3. The agent is a value: its tools and model handler are members; run it with the prompt
        var agent = new Agent()
            .withName("travel_concierge")
            .withInstructions("You are a helpful travel planning assistant.")
            .withTools(List.of(getWeather, calculateTripCost))
            .withModelHandler(model::answer);
        AgentRunResponse result = agent.run(prompt);
        System.out.println("Assistant: " + result.getContent());
        System.out.println("Tool calls: " + result.getToolCallsCount());
    }
}
