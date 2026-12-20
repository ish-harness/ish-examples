using System;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 01: Quickstart. An <see cref="Agent"/> value with two tools built from plain functions and short parameter lists,
/// answered offline by a scripted host model (the agent's model handler). There is no client to open or close.
/// </summary>
public static class Example01_Quickstart
{
    public static async Task RunAsync()
    {
        // 1. Tools: a name, a description, the parameters and the function that runs it
        var getWeather = new Tool("get_weather", "Get current weather conditions for a city.", "city: string",
            (args, _) => $"Weather in {(string?)args["city"]}: 72°F, Clear skies");
        var calculateTripCost = new Tool("calculate_trip_cost", "Calculate total estimated trip cost.",
            "days: integer, hotel_rate: number, flight_cost: number",
            (args, _) =>
            {
                var days = (int)args["days"]!;
                var total = days * (double)args["hotel_rate"]! + (double)args["flight_cost"]!;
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

        // 3. The agent is a value: its members define it, and each run sends them with the prompt
        var agent = new Agent
        {
            Name = "travel_concierge",
            Instructions = "You are a helpful travel planning assistant.",
            Tools = [getWeather, calculateTripCost],
            ModelHandler = (_, _) => model(),
        };
        var result = await agent.RunAsync(prompt);
        Console.WriteLine($"Assistant: {result.Content}");
        Console.WriteLine($"Tool calls: {result.ToolCallsCount}");
    }
}
