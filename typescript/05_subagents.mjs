/**
 * Example 05: Isolated Subagents.
 *
 * Demonstrates:
 * - An AsyncSubagent: the lead agent hands a task to a worker function that runs its own Agent
 *   (zero context pollution in the parent history)
 * - Scripted host models (async_model_handler) for both agents, so it runs offline
 */
import { Agent, AsyncSubagent, AsyncTool } from "ish-harness";
import { nextReply } from "./helpers.mjs";

function scripted(...responses) {
  const replies = [...responses];
  return async () => nextReply(replies);
}

// 1. Specialized tools for subagents
const searchMarketData = async (/** @type {any} */ { sector }) =>
  `Sector ${sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure.`;

const SEARCH_MARKET_DATA = new AsyncTool(
  "search_market_data",
  "Fetch recent trends for a market sector.",
  "sector: string",
  searchMarketData,
);

async function demoSyncIsolatedDelegation() {
  console.log("=== Example 05: Isolated Subagents ===");

  // 2. Worker subagent: its function runs a separate agent with its own tools and model
  const marketAnalyst = async (/** @type {any} */ args) => {
    const worker = new Agent({
      name: "market_analyst",
      instructions: "You analyze market trends concisely in 2 sentences.",
      tools: [SEARCH_MARKET_DATA],
      async_model_handler: scripted(
        { tool_calls: [{ id: "call_1", name: "search_market_data", arguments: { sector: "Semiconductor" } }] },
        { content: "Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver." },
      ),
    });
    return (await worker.runAsync(args.prompt)).content;
  };

  // 3. Lead agent has market_analyst as an isolated subagent
  const prompt = "Give me an executive briefing on the Semiconductor market.";
  const lead = new Agent({
    name: "lead_strategist",
    instructions: "You are a lead strategist. Delegate market research to your market_analyst subagent.",
    subagents: [new AsyncSubagent("market_analyst", "Analyzes market trends for a sector.", marketAnalyst)],
    async_model_handler: scripted(
      { tool_calls: [{ id: "call_2", name: "task", arguments: { subagent_name: "market_analyst", prompt: "Analyze the Semiconductor market." } }] },
      { content: "Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure." },
    ),
  });

  console.log(`User: ${prompt}`);
  const res = await lead.runAsync(prompt);
  console.log(`Lead Strategist Response: ${res.content}`);
  console.log(`Parent conversation history turns: ${(res.history ?? []).length}`);
  console.log("Notice: Subagent tool calls and internal deliberations were isolated to the child!");
}

demoSyncIsolatedDelegation().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
