/**
 * Example 01: Quickstart.
 *
 * Demonstrates:
 * - Opening the explicit IshClient
 * - Two host tools, each a descriptor plus a ToolHandler
 * - One typed agent run request answered by one typed response
 * - A scripted host model that answers offline: first it calls both tools, then it answers
 */
import { IshClient, ModelHandler, ToolHandler } from "ish-harness";
import { nextReply } from "./helpers.mjs";

// 1. Host tools: the descriptor tells the model what the tool is, the handler runs it
const getWeather = async (name, /** @type {any} */ { city }) => `Weather in ${city}: 72°F, Clear skies`;

const calculateTripCost = async (name, /** @type {any} */ { days, hotel_rate, flight_cost }) =>
  `Estimated trip cost for ${days} days: $${(days * hotel_rate + flight_cost).toFixed(2)}`;

const TOOLS = [
  {
    descriptor: {
      name: "get_weather",
      description: "Get current weather conditions for a city.",
      parameters: { type: "object", properties: { city: { type: "string" } }, required: ["city"] },
    },
    handler: ToolHandler.asynchronous(getWeather),
  },
  {
    descriptor: {
      name: "calculate_trip_cost",
      description: "Calculate total estimated trip cost.",
      parameters: {
        type: "object",
        properties: { days: { type: "integer" }, hotel_rate: { type: "number" }, flight_cost: { type: "number" } },
        required: ["days", "hotel_rate", "flight_cost"],
      },
    },
    handler: ToolHandler.asynchronous(calculateTripCost),
  },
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
  return ModelHandler.asynchronous(async () => nextReply(replies));
}

async function main() {
  const prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
  console.log("=== Example 01: Quickstart ===");
  console.log("Tools: get_weather, calculate_trip_cost");
  console.log(`User: ${prompt}`);

  // 3. Open the client, run the agent, close the client
  const client = await IshClient.openAsync({});
  try {
    const request = {
      agent_name: "travel_concierge",
      system_prompt: "You are a helpful travel planning assistant.",
      user_prompt: prompt,
    };
    const handlers = { tools: TOOLS, model: scriptedModel() };
    const result = await client.agentRunAsync(request, handlers);
    console.log(`Assistant: ${result.content}`);
    console.log(`Tool calls: ${result.tool_calls_count}`);
  } finally {
    await client.closeAsync();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
