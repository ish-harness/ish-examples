/**
 * Example 01: Basic Quickstart in TypeScript
 *
 * Demonstrates creating an agent with an in-memory tool and running it.
 */

import { Agent } from "ish-harness";

// Define a typed tool
const getWeather = {
  name: "get_weather",
  description: "Get the current weather observation for a city.",
  parameters: {
    type: "object",
    properties: {
      city: { type: "string", description: "The name of the city" },
    },
    required: ["city"],
  },
  execute: async ({ city }) => {
    return `The weather in ${city} is 72°F and sunny.`;
  },
};

async function main() {
  console.log("=== ISH TypeScript Quickstart ===");

  // Initialize Agent backed by the native Rust execution loop
  const agent = new Agent({
    name: "weather_assistant",
    instructions: "You are a helpful weather assistant. Use tools when needed.",
    model: {
      provider: "openai_chat",
      name: "gpt-4o-mini",
    },
    tools: [getWeather],
    max_turns: 3,
  });

  console.log("Agent configured with native Rust execution loop.");
  console.log("Registered tool:", getWeather.name);

  if (process.env.OPENAI_API_KEY) {
    console.log("Running agent: 'What is the weather in Oslo?'");
    const result = await agent.runAsync("What is the weather in Oslo?");
    console.log("\nAgent Response:\n" + result.content);
  } else {
    console.log("[Note] Set OPENAI_API_KEY to execute live model turns.");
    console.log("Native agent definition and tool schema validated successfully!");
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
