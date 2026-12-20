/**
 * Example 01: Quickstart.
 *
 * Demonstrates:
 * - An Agent value: no client to open or close
 * - Two tools, each an AsyncTool built from a plain function and a short parameter list
 * - One run answered by one AgentRunResponse
 * - A scripted host model (the agent's async_model_handler) that answers offline: first it calls both tools, then it answers
 */
import { Agent, AsyncTool } from "ish-harness";
import { nextReply } from "./helpers.mjs";

// 1. Tools: a name, a description, the parameters and the function that runs it
const getWeather = async (/** @type {any} */ { city }) => `Weather in ${city}: 72°F, Clear skies`;

const calculateTripCost = async (/** @type {any} */ { days, hotel_rate, flight_cost }) =>
  `Estimated trip cost for ${days} days: $${(days * hotel_rate + flight_cost).toFixed(2)}`;

const TOOLS = [
  new AsyncTool("get_weather", "Get current weather conditions for a city.", "city: string", getWeather),
  new AsyncTool(
    "calculate_trip_cost",
    "Calculate total estimated trip cost.",
    "days: integer, hotel_rate: number, flight_cost: number",
    calculateTripCost,
  ),
];

// 2. A scripted host model: each call to the model returns the next reply
function scriptedModel() {
  const replies = [
    {
      tool_calls: [
        { id: "call_1", name: "get_weather", arguments: { city: "Tokyo" } },
        { id: "call_2", name: "calculate_trip_cost", arguments: { days: 5, hotel_rate: 150.0, flight_cost: 900.0 } },
      ],
    },
    { content: "Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00." },
  ];
  return async () => nextReply(replies);
}

async function main() {
  const prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
  console.log("=== Example 01: Quickstart ===");
  console.log("Tools: get_weather, calculate_trip_cost");
  console.log(`User: ${prompt}`);

  // 3. The agent is a value: build it and run it
  const agent = new Agent({
    name: "travel_concierge",
    instructions: "You are a helpful travel planning assistant.",
    tools: TOOLS,
    async_model_handler: scriptedModel(),
  });
  const result = await agent.runAsync(prompt);
  console.log(`Assistant: ${result.content}`);
  console.log(`Tool calls: ${result.tool_calls_count}`);
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
