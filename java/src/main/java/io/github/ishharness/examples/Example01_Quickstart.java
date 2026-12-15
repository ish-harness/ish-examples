package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.HostTool;
import io.github.ishharness.IshClient;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Example 01: Quickstart.
 *
 * <ul>
 *   <li>Opening the explicit IshClient
 *   <li>Two host tools, each a ToolDescriptor plus a ToolHandler
 *   <li>One typed AgentRunRequest answered by one typed AgentRunResponse
 *   <li>A scripted host model that answers offline: first it calls both tools, then it answers
 * </ul>
 */
public final class Example01_Quickstart {
    public static void main(String[] args) throws Exception {
        // 1. Host tools: the descriptor tells the model what the tool is, the handler runs it
        HostTool getWeather = new HostTool(
            new ToolDescriptor()
                .withName("get_weather")
                .withDescription("Get current weather conditions for a city.")
                .withParameters(object("""
                    {"type": "object", "properties": {"city": {"type": "string"}}, "required": ["city"]}""")),
            ToolHandler.blocking((name, arguments, cancel) ->
                text("Weather in " + arguments.get("city").asText() + ": 72°F, Clear skies")));
        HostTool calculateTripCost = new HostTool(
            new ToolDescriptor()
                .withName("calculate_trip_cost")
                .withDescription("Calculate total estimated trip cost.")
                .withParameters(object("""
                    {"type": "object",
                     "properties": {"days": {"type": "integer"}, "hotel_rate": {"type": "number"}, "flight_cost": {"type": "number"}},
                     "required": ["days", "hotel_rate", "flight_cost"]}""")),
            ToolHandler.blocking((name, arguments, cancel) -> {
                int days = arguments.get("days").asInt();
                double total = days * arguments.get("hotel_rate").asDouble() + arguments.get("flight_cost").asDouble();
                return text(String.format(Locale.ROOT, "Estimated trip cost for %d days: $%.2f", days, total));
            }));

        // 2. A scripted host model: each call to the model returns the next reply
        var model = scripted(
            calls(call("get_weather", Map.of("city", "Tokyo")),
                call("calculate_trip_cost", Map.of("days", 5, "hotel_rate", 150.0, "flight_cost", 900.0))),
            reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."));

        String prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
        System.out.println("=== Example 01: Quickstart ===");
        System.out.println("Tools: get_weather, calculate_trip_cost");
        System.out.println("User: " + prompt);

        // 3. Open the client, run the agent, close the client
        try (IshClient client = IshClient.open(new ClientOptions())) {
            AgentRunRequest request = new AgentRunRequest()
                .withAgentName("travel_concierge")
                .withSystemPrompt("You are a helpful travel planning assistant.")
                .withUserPrompt(prompt);
            AgentHandlers handlers = new AgentHandlers().withTools(List.of(getWeather, calculateTripCost)).withModel(model);
            var result = client.agentRun(request, handlers, null);
            System.out.println("Assistant: " + result.content());
            System.out.println("Tool calls: " + result.toolCallsCount());
        }
    }
}
