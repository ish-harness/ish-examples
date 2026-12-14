package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.IshClient;
import java.util.List;
import java.util.Map;

public final class Example05_Subagents {
    public static void main(String[] args) throws Exception {
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            // 1. Specialized tools for subagents
            IshClient.Tool searchMarketData = tool("search_market_data", "Fetch recent trends for a market sector.",
                "{\"type\":\"object\",\"properties\":{\"sector\":{\"type\":\"string\"}},\"required\":[\"sector\"]}",
                arguments -> "Sector " + arguments.get("sector").asText() + ": Growth 14.2% YoY, Top driver: Cloud AI infrastructure.");

            // 2. Worker Subagents
            Agent marketAnalyst = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("market_analyst")
                .instructions("You analyze market trends concisely in 2 sentences.").build())
                .modelProvider(scripted(
                    calls(call("call_1", "search_market_data", Map.of("sector", "Semiconductor"))),
                    reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver.")))
                .tools(List.of(searchMarketData)));
            IshClient.Subagent analystSubagent = new IshClient.Subagent((IshClient.HostSubagentHandler) null, marketAnalyst,
                Map.of("name", "market_analyst", "description", "Analyzes market trends for a sector."));

            System.out.println("=== Example 05: Isolated Subagents ===");
            // Lead agent has market_analyst as an isolated subagent primitive
            Agent lead = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("lead_strategist")
                .instructions("You are a lead strategist. Delegate market research to your market_analyst subagent.").build())
                .modelProvider(scripted(
                    calls(call("call_1", "task", Map.of("subagent_name", "market_analyst", "prompt", "Analyze the Semiconductor market."))),
                    reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure.")))
                .subagents(List.of(analystSubagent)));

            String prompt = "Give me an executive briefing on the Semiconductor market.";
            System.out.println("User: " + prompt);
            JsonNode res = lead.runAsync(prompt).get();
            System.out.println("Lead Strategist Response: " + res.get("content").asText());
            System.out.println("Parent conversation history turns: " + res.get("history").size());
            System.out.println("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
        }
    }
}
