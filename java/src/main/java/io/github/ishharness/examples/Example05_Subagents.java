package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import java.util.List;
import java.util.Map;

/**
 * Example 05: Isolated Subagents.
 *
 * <ul>
 *   <li>A subagent: the lead agent hands a task to a worker function that runs its own agent (zero
 *       context pollution in the parent history)
 *   <li>Scripted host models for both agents, so it runs offline
 * </ul>
 */
public final class Example05_Subagents {
    // 1. Specialized tools for subagents
    static Object searchMarketData(ObjectNode arguments, Cancellation cancellation) {
        return "Sector " + arguments.get("sector").asText() + ": Growth 14.2% YoY, Top driver: Cloud AI infrastructure.";
    }

    private static final Tool SEARCH_MARKET_DATA = new Tool("search_market_data", "Fetch recent trends for a market sector.",
        "sector: string", Example05_Subagents::searchMarketData);

    // 2. Worker subagent: a plain function that runs a separate agent with its own tools and model
    static Object marketAnalyst(ObjectNode arguments, Cancellation cancellation) {
        var model = scripted(
            calls(call("call_1", "search_market_data", Map.of("sector", "Semiconductor"))),
            reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."));
        var worker = new Agent()
            .withName("market_analyst")
            .withInstructions("You analyze market trends concisely in 2 sentences.")
            .withTools(List.of(SEARCH_MARKET_DATA))
            .withModelHandler(model::answer);
        return worker.run(arguments.get("prompt").asText()).getContent();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 05: Isolated Subagents ===");
        // 3. Lead agent has market_analyst as an isolated subagent
        String prompt = "Give me an executive briefing on the Semiconductor market.";
        var model = scripted(
            calls(call("call_2", "task", Map.of("subagent_name", "market_analyst", "prompt", "Analyze the Semiconductor market."))),
            reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."));
        var lead = new Agent()
            .withName("lead_strategist")
            .withInstructions("You are a lead strategist. Delegate market research to your market_analyst subagent.")
            .withSubagents(List.of(new Subagent("market_analyst", "Analyzes market trends for a sector.",
                Example05_Subagents::marketAnalyst)))
            .withModelHandler(model::answer);

        System.out.println("User: " + prompt);
        var res = lead.run(prompt);
        System.out.println("Lead Strategist Response: " + res.getContent());
        System.out.println("Parent conversation history turns: " + res.getHistory().size());
        System.out.println("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
    }
}
