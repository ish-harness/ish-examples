/**
 * Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.
 *
 * Demonstrates:
 * - In-process real-time token and tool event streaming via async iterator
 * - Native HTTP & SSE API server (AgentHttpServer over the Rust HTTP server)
 * - Making client requests to GET /health, POST /run, and GET /stream (SSE)
 * - A scripted host model, so it runs offline
 */
import { Agent, AgentHttpServer, HostModelProvider, IshClient, tool } from "ish-harness";
import { canonical, scriptedResponses } from "./helpers.mjs";

// 1. Custom tool
const getSystemLoad = tool(async () => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42", {
  name: "get_system_load",
  description: "Check current system CPU and memory load.",
  parameters: { type: "object", properties: {} },
});

async function demoInProcessStreaming(agent) {
  console.log("PART 1: In-Process Real-Time Event Streaming");
  const prompt = "Check current system load and summarize in 2 sentences.";
  console.log(`User: ${prompt}`);

  let tokenCount = 0;
  for await (const event of agent.streamAsync(prompt)) {
    if (event.event_type === "token") {
      console.log(`   Event: token ${event.data}`);
      tokenCount += 1;
    } else if (event.event_type === "tool_start" || event.event_type === "tool_end") {
      console.log(`   Event: ${event.event_type} ${event.data.name}`);
    } else if (event.event_type === "done") {
      console.log("   Event: done");
    }
  }
  console.log(`   Streamed ${tokenCount} token chunks.`);
}

async function demoNativeHttpServer(ish, agent) {
  console.log("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

  const server = new AgentHttpServer(
    ish,
    { runAsync: (prompt) => agent.runAsync(prompt), streamAsync: (prompt) => agent.streamAsync(prompt) },
    { host: "127.0.0.1", port: 0 },
  );
  const { port } = server.start();
  const base = `http://127.0.0.1:${port}`;

  try {
    // 1. Health check
    const health = await fetch(`${base}/health`);
    console.log(`1. GET /health -> Status ${health.status}: ${canonical(await health.json())}`);

    // 2. Synchronous run endpoint
    const run = await fetch(`${base}/run`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "What is 15 * 8?" }),
    });
    const runData = await run.json();
    console.log(`2. POST /run -> Status ${run.status}`);
    console.log(`   Output: ${runData.content}`);
    console.log(`   Trace recorded: ${Boolean(runData.trace_id)}`);

    // 3. Server-Sent Events (SSE) streaming endpoint
    const sse = await fetch(`${base}/stream?prompt=Say+hello+in+French`);
    const contentType = (sse.headers.get("content-type") ?? "").split(";")[0];
    console.log(`3. GET /stream (Server-Sent Events) -> Status ${sse.status} (${contentType})`);
    const events = [];
    let tokenText = "";
    for (const line of (await sse.text()).split("\n")) {
      if (line.startsWith("event:")) events.push(line.slice("event:".length).trim());
      else if (line.startsWith("data:") && events.at(-1) === "token") tokenText = JSON.parse(line.slice("data:".length)).data;
    }
    console.log(`   SSE events: ${events.join(", ")}`);
    console.log(`   SSE token data: ${tokenText}`);
  } finally {
    await server.stopAsync();
    server.close();
  }
}

async function main() {
  const ish = new IshClient();
  try {
    const agent = new Agent(ish, {
      agent_name: "stream_demo_agent",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "get_system_load", arguments: {} }] },
        { content: "CPU load is 18.4% and memory use is 6.2GB of 32GB." },
        { content: "15 * 8 is 120." },
        { content: "Bonjour !" },
      )),
      instructions: "You are a real-time system monitoring assistant.",
      tools: [getSystemLoad],
    });
    console.log("=== Example 09: Streaming & HTTP/SSE Server ===");
    await demoInProcessStreaming(agent);
    await demoNativeHttpServer(ish, agent);
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
