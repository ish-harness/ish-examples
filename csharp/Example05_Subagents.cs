using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example05_Subagents
{
    public static async Task RunAsync()
    {
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());

        // 1. Specialized tools for subagents
        var searchMarketData = MakeTool("search_market_data", "Fetch recent trends for a market sector.",
            new { type = "object", properties = new { sector = new { type = "string" } }, required = new[] { "sector" } },
            args => $"Sector {args.GetProperty("sector").GetString()}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.");

        // 2. Worker Subagents
        var marketAnalyst = new Agent(ish, new AgentRequest
        {
            AgentName = "market_analyst",
            ModelProvider = Scripted(
                Calls(Call("call_1", "search_market_data", new { sector = "Semiconductor" })),
                Reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver.")),
            Instructions = "You analyze market trends concisely in 2 sentences.",
            Tools = [searchMarketData],
        });
        var analystSubagent = new Subagent(
            execute: null,
            agentInstance: marketAnalyst,
            options: new Dictionary<string, object?> { ["name"] = "market_analyst", ["description"] = "Analyzes market trends for a sector." });

        Console.WriteLine("=== Example 05: Isolated Subagents ===");
        // Lead agent has market_analyst as an isolated subagent primitive
        var lead = new Agent(ish, new AgentRequest
        {
            AgentName = "lead_strategist",
            ModelProvider = Scripted(
                Calls(Call("call_1", "task", new { subagent_name = "market_analyst", prompt = "Analyze the Semiconductor market." })),
                Reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure.")),
            Instructions = "You are a lead strategist. Delegate market research to your market_analyst subagent.",
            Subagents = [analystSubagent],
        });

        var prompt = "Give me an executive briefing on the Semiconductor market.";
        Console.WriteLine($"User: {prompt}");
        var res = await lead.RunAsync(prompt);
        Console.WriteLine($"Lead Strategist Response: {res.GetProperty("content").GetString()}");
        Console.WriteLine($"Parent conversation history turns: {res.GetProperty("history").GetArrayLength()}");
        Console.WriteLine("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    }
}
