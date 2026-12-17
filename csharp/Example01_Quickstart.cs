using System;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example01_Quickstart
{
    public static async Task RunAsync()
    {
        // 1. Host tools: the descriptor tells the model what the tool is, the handler runs it
        var getWeather = MakeTool("get_weather", "Get current weather conditions for a city.",
            new { type = "object", properties = new { city = new { type = "string" } }, required = new[] { "city" } },
            args => $"Weather in {args.GetProperty("city").GetString()}: 72°F, Clear skies");
        var calculateTripCost = MakeTool("calculate_trip_cost", "Calculate total estimated trip cost.",
            new
            {
                type = "object",
                properties = new { days = new { type = "integer" }, hotel_rate = new { type = "number" }, flight_cost = new { type = "number" } },
                required = new[] { "days", "hotel_rate", "flight_cost" },
            },
            args =>
            {
                var days = args.GetProperty("days").GetInt32();
                var total = days * args.GetProperty("hotel_rate").GetDouble() + args.GetProperty("flight_cost").GetDouble();
                return $"Estimated trip cost for {days} days: ${total:F2}";
            });

        // 2. A scripted host model answers offline: first it calls both tools, then it answers
        var model = Scripted(
            Calls(
                Call("call_1", "get_weather", new { city = "Tokyo" }),
                Call("call_2", "calculate_trip_cost", new { days = 5, hotel_rate = 150.0, flight_cost = 900.0 })),
            Reply("Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."));

        var prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
        Console.WriteLine("=== Example 01: Quickstart ===");
        Console.WriteLine("Tools: get_weather, calculate_trip_cost");
        Console.WriteLine($"User: {prompt}");

        // 3. Open the client, run the agent, close the client
        using var client = await IshClient.OpenAsync(new ClientOptions());
        var request = new AgentRunRequest
        {
            AgentName = "travel_concierge",
            SystemPrompt = "You are a helpful travel planning assistant.",
            UserPrompt = prompt,
        };
        var result = await client.AgentRunAsync(request, new AgentHandlers { Tools = [getWeather, calculateTripCost], Model = model });
        Console.WriteLine($"Assistant: {result.Content}");
        Console.WriteLine($"Tool calls: {result.ToolCallsCount}");
    }
}
