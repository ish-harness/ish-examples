/**
 * Example 05: Isolated Subagents.
 *
 * Demonstrates:
 * - A host subagent: the lead agent hands a task to a worker that runs its own agent
 *   (zero context pollution in the parent history)
 * - Scripted host models for both agents, so it runs offline
 */
import { IshClient, ModelHandler, ToolHandler } from "ish-harness";
import { nextReply } from "./helpers.mjs";

function scripted(...responses) {
  const replies = [...responses];
  return ModelHandler.asynchronous(async () => nextReply(replies));
}

// 1. Specialized tools for subagents
const searchMarketData = async (name, /** @type {any} */ { sector }) =>
  `Sector ${sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.`;

const SEARCH_MARKET_DATA = {
  descriptor: {
    name: "search_market_data",
    description: "Fetch recent trends for a market sector.",
    parameters: { type: "object", properties: { sector: { type: "string" } }, required: ["sector"] },
  },
  handler: ToolHandler.asynchronous(searchMarketData),
};

async function demoSyncIsolatedDelegation() {
  console.log("=== Example 05: Isolated Subagents ===");
  const client = await IshClient.openAsync({});

  // 2. Worker subagent: its handler runs a separate agent with its own tools and model
  const marketAnalyst = async (name, args) => {
    const worker = {
      agent_name: "market_analyst",
      system_prompt: "You analyze market trends concisely in 2 sentences.",
      user_prompt: args.prompt,
    };
    const workerHandlers = {
      tools: [SEARCH_MARKET_DATA],
      model: scripted(
        { tool_calls: [{ id: "call_1", name: "search_market_data", arguments: { sector: "Semiconductor" } }] },
        { content: "Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver." },
      ),
    };
    return (await client.agentRunAsync(worker, workerHandlers)).content;
  };

  // 3. Lead agent has market_analyst as an isolated subagent primitive
  const lead = {
    agent_name: "lead_strategist",
    system_prompt: "You are a lead strategist. Delegate market research to your market_analyst subagent.",
    user_prompt: "Give me an executive briefing on the Semiconductor market.",
  };
  const leadHandlers = {
    hostSubagents: [{
      descriptor: { name: "market_analyst", description: "Analyzes market trends for a sector." },
      handler: ToolHandler.asynchronous(marketAnalyst),
    }],
    model: scripted(
      { tool_calls: [{ id: "call_2", name: "task", arguments: { subagent_name: "market_analyst", prompt: "Analyze the Semiconductor market." } }] },
      { content: "Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure." },
    ),
  };

  console.log(`User: ${lead.user_prompt}`);
  const res = await client.agentRunAsync(lead, leadHandlers);
  console.log(`Lead Strategist Response: ${res.content}`);
  console.log(`Parent conversation history turns: ${(res.history ?? []).length}`);
  console.log("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
  await client.closeAsync();
}

demoSyncIsolatedDelegation().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
