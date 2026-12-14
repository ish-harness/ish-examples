/**
 * Example 05: Isolated Subagents.
 *
 * Demonstrates:
 * - Synchronous isolated subagent handoff (zero context pollution in parent history)
 * - Scripted host models for both agents, so it runs offline
 */
import { Agent, HostModelProvider, IshClient, Subagent, tool } from "ish-harness";
import { scriptedResponses } from "./helpers.mjs";

// 1. Specialized tools for subagents
const searchMarketData = tool(
  async ({ sector }) => `Sector ${sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.`,
  {
    name: "search_market_data",
    description: "Fetch recent trends for a market sector.",
    parameters: { type: "object", properties: { sector: { type: "string" } }, required: ["sector"] },
  },
);

async function main() {
  const ish = new IshClient();
  try {
    // 2. Worker Subagents
    const marketAnalyst = new Agent(ish, {
      agent_name: "market_analyst",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "search_market_data", arguments: { sector: "Semiconductor" } }] },
        { content: "Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver." },
      )),
      instructions: "You analyze market trends concisely in 2 sentences.",
      tools: [searchMarketData],
    });

    console.log("=== Example 05: Isolated Subagents ===");
    // Lead agent has market_analyst as an isolated subagent primitive
    const lead = new Agent(ish, {
      agent_name: "lead_strategist",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "task", arguments: { subagent_name: "market_analyst", prompt: "Analyze the Semiconductor market." } }] },
        { content: "Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure." },
      )),
      instructions: "You are a lead strategist. Delegate market research to your market_analyst subagent.",
      subagents: [new Subagent({ agent_instance: marketAnalyst, name: "market_analyst", description: "Analyzes market trends for a sector." })],
    });

    const prompt = "Give me an executive briefing on the Semiconductor market.";
    console.log(`User: ${prompt}`);
    const res = await lead.runAsync(prompt);
    console.log(`Lead Strategist Response: ${res.content}`);
    console.log(`Parent conversation history turns: ${res.history.length}`);
    console.log("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
