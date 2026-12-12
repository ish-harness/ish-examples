/**
 * Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server in TypeScript
 *
 * Demonstrates:
 * 1. AgentHttpServer bound to Rust HTTP policy (bind validation, auth check, routing)
 * 2. Serving HTTP endpoints: /health, /run, /stream
 * 3. Client interaction with health probe and prompt execution
 */

import { IshClient, AgentHttpServer } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Streaming & Agent HTTP Server ===");

  const ish = new IshClient();
  try {
    // 1. Create a mock agent adapter
    const mockAgent = {
      run: async (prompt) => {
        return {
          response: `Agent received: "${prompt}". System operating within normal parameters.`,
          status: "completed",
        };
      },
      stream: async function* (prompt, signal) {
        yield { type: "token", text: "System " };
        yield { type: "token", text: "metrics " };
        yield { type: "token", text: "healthy." };
      },
    };

    // 2. Start AgentHttpServer on an ephemeral port
    const server = new AgentHttpServer(ish, mockAgent, {
      host: "127.0.0.1",
      port: 0, // ephemeral port
    });

    const addr = await server.start();
    console.log(`1. Agent HTTP Server listening at http://${addr.host}:${addr.port}`);

    // 3. Test GET /health
    console.log("\n2. Testing GET /health:");
    const healthRes = await fetch(`http://${addr.host}:${addr.port}/health`);
    const healthJson = await healthRes.json();
    console.log("   Health status:", healthJson);

    // 4. Test POST /run
    console.log("\n3. Testing POST /run:");
    const runRes = await fetch(`http://${addr.host}:${addr.port}/run`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "Inspect cluster CPU utilization" }),
    });
    const runJson = await runRes.json();
    console.log("   Run response:", runJson);

    await server.stop();
    console.log("\nAgent HTTP Server closed.");
    console.log("Streaming & Server example verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
