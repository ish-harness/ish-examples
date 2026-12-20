using System;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 05: Isolated subagents. The lead <see cref="Agent"/> hands a task to an <see cref="AsyncSubagent"/> whose function
/// runs its own worker agent, so the worker's tool calls stay out of the parent history. Both agents use scripted host models.
/// </summary>
public static class Example05_Subagents
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 05: Isolated Subagents ===");

        // 1. Specialized tools for subagents
        var searchMarketData = new Tool("search_market_data", "Fetch recent trends for a market sector.", "sector: string",
            (args, _) => $"Sector {(string?)args["sector"]}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.");

        // 2. Worker subagent: its function runs a separate agent with its own tools and model
        var marketAnalyst = new AsyncSubagent("market_analyst", "Analyzes market trends for a sector.", async (arguments, cancellation) =>
        {
            var model = Scripted(
                Calls(Call("call_1", "search_market_data", new { sector = "Semiconductor" })),
                Reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."));
            var worker = new Agent
            {
                Name = "market_analyst",
                Instructions = "You analyze market trends concisely in 2 sentences.",
                Tools = [searchMarketData],
                ModelHandler = (_, _) => model(),
            };
            return (await worker.RunAsync((string)arguments["prompt"]!, cancellation: cancellation)).Content;
        });

        // 3. Lead agent has market_analyst as an isolated subagent primitive
        var leadModel = Scripted(
            Calls(Call("call_2", "task", new { subagent_name = "market_analyst", prompt = "Analyze the Semiconductor market." })),
            Reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."));
        var lead = new Agent
        {
            Name = "lead_strategist",
            Instructions = "You are a lead strategist. Delegate market research to your market_analyst subagent.",
            Subagents = [marketAnalyst],
            ModelHandler = (_, _) => leadModel(),
        };

        var prompt = "Give me an executive briefing on the Semiconductor market.";
        Console.WriteLine($"User: {prompt}");
        var res = await lead.RunAsync(prompt);
        Console.WriteLine($"Lead Strategist Response: {res.Content}");
        Console.WriteLine($"Parent conversation history turns: {res.History?.Count ?? 0}");
        Console.WriteLine("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    }
}
