/**
 * Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.
 *
 * Demonstrates:
 * - In-process real-time token and tool event streaming through an AgentStream
 * - Native HTTP & SSE API server (AgentHttpServer over the Rust HTTP server)
 * - Making client requests to GET /health, POST /run, and GET /stream (SSE)
 * - A scripted host model, so it runs offline
 */
import { IshClient, ModelHandler, ToolHandler } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

// 1. Custom tool (a stream and the HTTP server call blocking handlers)
const getSystemLoad = () => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42";

const SYSTEM_LOAD_TOOL = {
  descriptor: {
    name: "get_system_load",
    description: "Check current system CPU and memory load.",
    parameters: { type: "object", properties: {} },
  },
  handler: ToolHandler.blocking(getSystemLoad),
};

function scriptedModel() {
  const replies = [
    { tool_calls: [{ id: "call_1", name: "get_system_load", arguments: {} }] },
    { content: "CPU load is 18.4% and memory use is 6.2GB of 32GB." },
    { content: "15 * 8 is 120." },
    { content: "Bonjour !" },
  ];
  return ModelHandler.blocking(() => nextReply(replies));
}

const HANDLERS = { tools: [SYSTEM_LOAD_TOOL], model: scriptedModel() };

function agentRequest(prompt) {
  return {
    agent_name: "stream_demo_agent",
    system_prompt: "You are a real-time system monitoring assistant.",
    user_prompt: prompt,
  };
}

async function demoInProcessStreaming(client) {
  console.log("PART 1: In-Process Real-Time Event Streaming");

  const prompt = "Check current system load and summarize in 2 sentences.";
  console.log(`User: ${prompt}`);

  let tokenCount = 0;
  const stream = await client.agentStreamAsync(agentRequest(prompt), HANDLERS);
  try {
    for await (const event of stream) {
      if (event.event_type === "token") {
        console.log(`   Event: token ${event.data}`);
        tokenCount += 1;
      } else if (event.event_type === "tool_start" || event.event_type === "tool_end") {
        console.log(`   Event: ${event.event_type} ${event.data.name}`);
      } else if (event.event_type === "done") {
        console.log("   Event: done");
      }
    }
  } finally {
    await stream.closeAsync();
  }
  console.log(`   Streamed ${tokenCount} token chunks.`);
}

async function demoNativeHttpServer(client) {
  console.log("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

  const streams = new Map();

  // The server calls these handlers: run answers POST /run, stream/stream_next/stream_close
  // feed GET /stream one event at a time.
  const run = (name, args) => {
    const result = client.agentRun(agentRequest(args.prompt), HANDLERS);
    return { content: result.content, trace_id: result.trace_id };
  };

  const streamOpen = (name, args) => {
    const stream = client.agentStream(agentRequest(args.prompt), HANDLERS);
    streams.set(args.request_id, { stream, events: stream[Symbol.iterator]() });
    return null;
  };

  const streamNext = (name, args) => {
    const next = streams.get(args.request_id).events.next();
    return { events: next.done ? [] : [next.value], done: next.done };
  };

  const streamClose = (name, args) => {
    const { stream } = streams.get(args.request_id);
    streams.delete(args.request_id);
    stream.close();
    return null;
  };

  const server = await client.openHttpServerAsync(
    { handlers: ["run", "stream"], options: { host: "127.0.0.1", port: 0 } },
    {
      run: ToolHandler.blocking(run),
      stream: ToolHandler.blocking(streamOpen),
      stream_next: ToolHandler.blocking(streamNext),
      stream_close: ToolHandler.blocking(streamClose),
    },
  );
  const port = (await server.startAsync({})).port;
  const base = `http://127.0.0.1:${port}`;

  try {
    // 1. Health check
    const health = await fetch(`${base}/health`);
    console.log(`1. GET /health -> Status ${health.status}: ${canonical(await health.json())}`);

    // 2. Synchronous run endpoint
    const runResponse = await fetch(`${base}/run`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "What is 15 * 8?" }),
    });
    const runData = /** @type {any} */ (await runResponse.json());
    console.log(`2. POST /run -> Status ${runResponse.status}`);
    console.log(`   Output: ${runData.content}`);
    console.log(`   Trace recorded: ${String(Boolean(runData.trace_id))}`);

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
    await server.stopAsync({});
    await server.closeAsync();
  }
}

async function main() {
  console.log("=== Example 09: Streaming & HTTP/SSE Server ===");
  const client = await IshClient.openAsync({});
  try {
    await demoInProcessStreaming(client);
    await demoNativeHttpServer(client);
  } finally {
    await client.closeAsync();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
