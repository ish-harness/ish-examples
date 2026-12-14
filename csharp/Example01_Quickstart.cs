using System;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example01_Quickstart
{
    public static Task RunAsync()
    {
        // 1. Define tools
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

        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());

        // 3. Create the Agent
        var agent = new Agent(ish, new AgentRequest
        {
            AgentName = "travel_concierge",
            ModelProvider = model,
            Instructions = "You are a helpful travel planning assistant.",
            Tools = [getWeather, calculateTripCost],
        });

        var prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
        Console.WriteLine("=== Example 01: Quickstart ===");
        Console.WriteLine("Tools: get_weather, calculate_trip_cost");
        Console.WriteLine($"User: {prompt}");
        var result = agent.Run(prompt);
        Console.WriteLine($"Assistant: {result.GetProperty("content").GetString()}");
        Console.WriteLine($"Tool calls: {result.GetProperty("tool_calls_count").GetInt64()}");
        return Task.CompletedTask;
    }
}
