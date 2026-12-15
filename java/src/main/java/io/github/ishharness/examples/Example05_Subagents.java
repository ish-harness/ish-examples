package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.HostSubagent;
import io.github.ishharness.HostSubagentDescriptor;
import io.github.ishharness.HostTool;
import io.github.ishharness.IshClient;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
import java.util.List;
import java.util.Map;

/**
 * Example 05: Isolated Subagents.
 *
 * <ul>
 *   <li>A host subagent: the lead agent hands a task to a worker that runs its own agent (zero context
 *       pollution in the parent history)
 *   <li>Scripted host models for both agents, so it runs offline
 * </ul>
 */
public final class Example05_Subagents {
    // 1. Specialized tools for subagents
    private static final HostTool SEARCH_MARKET_DATA = new HostTool(
        new ToolDescriptor()
            .withName("search_market_data")
            .withDescription("Fetch recent trends for a market sector.")
            .withParameters(object("""
                {"type": "object", "properties": {"sector": {"type": "string"}}, "required": ["sector"]}""")),
        ToolHandler.blocking((name, arguments, cancel) ->
            text("Sector " + arguments.get("sector").asText() + ": Growth 14.2% YoY, Top driver: Cloud AI infrastructure.")));

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 05: Isolated Subagents ===");
        try (IshClient client = IshClient.open(new ClientOptions())) {
            // 2. Worker subagent: its handler runs a separate agent with its own tools and model
            ToolHandler marketAnalyst = ToolHandler.blocking((name, arguments, cancel) -> {
                AgentRunRequest worker = new AgentRunRequest()
                    .withAgentName("market_analyst")
                    .withSystemPrompt("You analyze market trends concisely in 2 sentences.")
                    .withUserPrompt(arguments.get("prompt").asText());
                AgentHandlers workerHandlers = new AgentHandlers()
                    .withTools(List.of(SEARCH_MARKET_DATA))
                    .withModel(scripted(
                        calls(call("search_market_data", Map.of("sector", "Semiconductor"))),
                        reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver.")));
                return text(client.agentRun(worker, workerHandlers, null).content());
            });

            // 3. Lead agent has market_analyst as an isolated subagent primitive
            String prompt = "Give me an executive briefing on the Semiconductor market.";
            AgentRunRequest lead = new AgentRunRequest()
                .withAgentName("lead_strategist")
                .withSystemPrompt("You are a lead strategist. Delegate market research to your market_analyst subagent.")
                .withUserPrompt(prompt);
            AgentHandlers leadHandlers = new AgentHandlers()
                .withHostSubagents(List.of(new HostSubagent(
                    new HostSubagentDescriptor()
                        .withName("market_analyst")
                        .withDescription("Analyzes market trends for a sector."),
                    marketAnalyst)))
                .withModel(scripted(
                    calls(call("task", Map.of("subagent_name", "market_analyst", "prompt", "Analyze the Semiconductor market."))),
                    reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure.")));

            System.out.println("User: " + prompt);
            var res = client.agentRun(lead, leadHandlers, null);
            System.out.println("Lead Strategist Response: " + res.content());
            System.out.println("Parent conversation history turns: " + res.history().size());
            System.out.println("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
        }
    }
}
