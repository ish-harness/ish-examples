using System;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example05_Subagents
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 05: Isolated Subagents ===");
        using var client = await IshClient.OpenAsync(new ClientOptions());

        // 1. Specialized tools for subagents
        var searchMarketData = MakeTool("search_market_data", "Fetch recent trends for a market sector.",
            new { type = "object", properties = new { sector = new { type = "string" } }, required = new[] { "sector" } },
            args => $"Sector {args.GetProperty("sector").GetString()}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.");

        // 2. Worker subagent: its handler runs a separate agent with its own tools and model
        var marketAnalyst = ToolHandler.Asynchronous(async (_, arguments, cancellation) =>
        {
            var worker = new AgentRunRequest
            {
                AgentName = "market_analyst",
                SystemPrompt = "You analyze market trends concisely in 2 sentences.",
                UserPrompt = arguments.GetProperty("prompt").GetString(),
            };
            var workerHandlers = new AgentHandlers
            {
                Tools = [searchMarketData],
                Model = Scripted(
                    Calls(Call("call_1", "search_market_data", new { sector = "Semiconductor" })),
                    Reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver.")),
            };
            return JsonSerializer.SerializeToElement((await client.AgentRunAsync(worker, workerHandlers, cancellation)).Content);
        });

        // 3. Lead agent has market_analyst as an isolated subagent primitive
        var lead = new AgentRunRequest
        {
            AgentName = "lead_strategist",
            SystemPrompt = "You are a lead strategist. Delegate market research to your market_analyst subagent.",
            UserPrompt = "Give me an executive briefing on the Semiconductor market.",
        };
        var leadHandlers = new AgentHandlers
        {
            HostSubagents =
            [
                new HostSubagent
                {
                    Descriptor = new HostSubagentDescriptor { Name = "market_analyst", Description = "Analyzes market trends for a sector." },
                    Handler = marketAnalyst,
                },
            ],
            Model = Scripted(
                Calls(Call("call_2", "task", new { subagent_name = "market_analyst", prompt = "Analyze the Semiconductor market." })),
                Reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure.")),
        };

        Console.WriteLine($"User: {lead.UserPrompt}");
        var res = await client.AgentRunAsync(lead, leadHandlers);
        Console.WriteLine($"Lead Strategist Response: {res.Content}");
        Console.WriteLine($"Parent conversation history turns: {res.History?.Count ?? 0}");
        Console.WriteLine("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    }
}
