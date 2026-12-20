/**
 * Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.
 *
 * Demonstrates:
 * - In-process real-time token and tool event streaming through an AgentStream (Agent.stream)
 * - Native HTTP & SSE API server (HttpServer over the Rust HTTP server; its routes are Tool values)
 * - Making client requests to GET /health, POST /run, and GET /stream (SSE)
 * - A scripted host model (the agent's model_handler), so it runs offline
 */
import { Agent, HttpServer, Tool } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

// 1. Custom tool (a stream and the HTTP server call blocking functions)
const getSystemLoad = () => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42";

const SYSTEM_LOAD_TOOL = new Tool("get_system_load", "Check current system CPU and memory load.", "", getSystemLoad);

function scriptedModel() {
  const replies = [
    { tool_calls: [{ id: "call_1", name: "get_system_load", arguments: {} }] },
    { content: "CPU load is 18.4% and memory use is 6.2GB of 32GB." },
    { content: "15 * 8 is 120." },
    { content: "Bonjour !" },
  ];
  return () => nextReply(replies);
}

// One agent value serves every run and stream below.
const AGENT = new Agent({
  name: "stream_demo_agent",
  instructions: "You are a real-time system monitoring assistant.",
  tools: [SYSTEM_LOAD_TOOL],
  model_handler: scriptedModel(),
});

async function demoInProcessStreaming() {
  console.log("PART 1: In-Process Real-Time Event Streaming");

  const prompt = "Check current system load and summarize in 2 sentences.";
  console.log(`User: ${prompt}`);

  let tokenCount = 0;
  const stream = await AGENT.streamAsync(prompt);
  try {
    for await (const event of stream) {
      if (event.event_type === "token") {
        console.log(`   Event: token ${event.data}`);
        tokenCount += 1;
      } else if (event.event_type === "tool_start" || event.event_type === "tool_end") {
        console.log(`   Event: ${event.event_type} ${/** @type {any} */ (event.data).name}`);
      } else if (event.event_type === "done") {
        console.log("   Event: done");
      }
    }
  } finally {
    await stream.closeAsync();
  }
  console.log(`   Streamed ${tokenCount} token chunks.`);
}

async function demoNativeHttpServer() {
  console.log("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)");

  const streams = new Map();

  // The server calls these functions: run answers POST /run, stream/stream_next/stream_close
  // feed GET /stream one event at a time.
  const run = (/** @type {any} */ args) => {
    const result = AGENT.run(args.prompt);
    return { content: result.content, trace_id: result.trace_id };
  };

  const streamOpen = (/** @type {any} */ args) => {
    const stream = AGENT.stream(args.prompt);
    streams.set(args.request_id, { stream, events: stream[Symbol.iterator]() });
    return null;
  };

  const streamNext = (/** @type {any} */ args) => {
    const next = streams.get(args.request_id).events.next();
    return { events: next.done ? [] : [next.value], done: next.done };
  };

  const streamClose = (/** @type {any} */ args) => {
    const { stream } = streams.get(args.request_id);
    streams.delete(args.request_id);
    stream.close();
    return null;
  };

  const server = new HttpServer(
    [
      new Tool("run", "Answers POST /run with one agent run.", "prompt: string", run),
      new Tool("stream", "Opens the agent stream behind GET /stream.", "request_id: string, prompt: string", streamOpen),
      new Tool("stream_next", "Returns the next event of an open stream.", "request_id: string", streamNext),
      new Tool("stream_close", "Closes an open stream.", "request_id: string", streamClose),
    ],
    { host: "127.0.0.1", port: 0 },
  );
  const port = (await server.startAsync()).port;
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
    await server.stopAsync();
    await server.closeAsync();
  }
}

async function main() {
  console.log("=== Example 09: Streaming & HTTP/SSE Server ===");
  await demoInProcessStreaming();
  await demoNativeHttpServer();
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
