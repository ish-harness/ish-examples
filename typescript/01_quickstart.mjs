/**
 * Example 01: Quickstart.
 *
 * An agent with two host tools and a scripted host model, so it runs offline.
 */
import { Agent, HostModelProvider, IshClient, tool } from "ish-harness";

// 1. Define tools
const getWeather = tool(async ({ city }) => `Weather in ${city}: 72°F, Clear skies`, {
  name: "get_weather",
  description: "Get current weather conditions for a city.",
  parameters: { type: "object", properties: { city: { type: "string" } }, required: ["city"] },
});

const calculateTripCost = tool(
  async ({ days, hotel_rate, flight_cost }) =>
    `Estimated trip cost for ${days} days: $${(days * hotel_rate + flight_cost).toFixed(2)}`,
  {
    name: "calculate_trip_cost",
    description: "Calculate total estimated trip cost.",
    parameters: {
      type: "object",
      properties: { days: { type: "integer" }, hotel_rate: { type: "number" }, flight_cost: { type: "number" } },
      required: ["days", "hotel_rate", "flight_cost"],
    },
  },
);

// 2. A scripted host model answers offline: first it calls both tools, then it answers
const replies = [
  {
    tool_calls: [
      { id: "call_1", name: "get_weather", arguments: { city: "Tokyo" } },
      { id: "call_2", name: "calculate_trip_cost", arguments: { days: 5, hotel_rate: 150.0, flight_cost: 900.0 } },
    ],
  },
  { content: "Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00." },
];
const model = new HostModelProvider(() => replies.shift());

async function main() {
  const ish = new IshClient();
  try {
    // 3. Create the Agent
    const agent = new Agent(ish, {
      agent_name: "travel_concierge",
      model_provider: model,
      instructions: "You are a helpful travel planning assistant.",
      tools: [getWeather, calculateTripCost],
    });
    const prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900.";
    console.log("=== Example 01: Quickstart ===");
    console.log("Tools: get_weather, calculate_trip_cost");
    console.log(`User: ${prompt}`);
    const result = await agent.runAsync(prompt);
    console.log(`Assistant: ${result.content}`);
    console.log(`Tool calls: ${result.tool_calls_count}`);
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
