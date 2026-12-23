/**
 * Example 04: serve and use Model Context Protocol (MCP) tools.
 *
 * The example serves two Tool values with an McpServer over a local HTTP endpoint (Rust validates
 * every request and builds every response), loads them back with an McpClient, calls one
 * directly, and then gives the same client to an agent (mcp_clients) backed by a scripted
 * host model. It runs without an API key.
 *
 * An McpClient connects when it is constructed, and construction blocks the thread, so the HTTP
 * endpoint runs in a worker thread: the main thread constructs the client while the worker answers.
 */
import { createServer } from "node:http";
import { Worker, isMainThread, parentPort } from "node:worker_threads";
import { Agent, McpClient, McpServer, Tool } from "ish-harness";
import { nextReply } from "./helpers.mjs";

const PRICES = { AAPL: 224.5, GOOG: 178.3, MSFT: 418.2, TSLA: 250.1 };
const RATES = { USD: 1.0, EUR: 0.92, GBP: 0.77, JPY: 152.0 };

function lookupStockPrice(/** @type {any} */ { symbol = "UNKNOWN" }) {
  const upper = String(symbol).toUpperCase();
  return `Ticker ${upper}: Price $${(PRICES[upper] ?? 100.0).toFixed(2)} USD (+1.45% today)`;
}

function calculateCurrencyExchange(/** @type {any} */ { amount = 0.0, from_currency = "USD", to_currency = "EUR" }) {
  const source = String(from_currency).toUpperCase();
  const target = String(to_currency).toUpperCase();
  const converted = (Number(amount) / (RATES[source] ?? 1.0)) * (RATES[target] ?? 1.0);
  return `${Number(amount).toFixed(2)} ${source} = ${converted.toFixed(2)} ${target}`;
}

// The tools the server serves: each is a name, a description, its parameters and its function.
const TOOLS = [
  new Tool("lookup_stock_price", "Fetch the latest stock price and ticker statistics.", "symbol: string", lookupStockPrice),
  new Tool(
    "calculate_currency_exchange",
    "Convert an amount between two currencies.",
    "amount: number, from_currency: string, to_currency: string",
    calculateCurrencyExchange,
  ),
];

/** The worker: serve the McpServer over HTTP and report the port to the main thread. */
function serveInWorker() {
  const server = new McpServer({ server_name: "sample-mcp-server", server_version: "1.0.0" });
  const http = createServer((request, response) => {
    const chunks = [];
    request.on("data", (chunk) => chunks.push(chunk));
    request.on("end", async () => {
      const body = JSON.parse(Buffer.concat(chunks).toString("utf8"));
      const reply = await server.handleAsync(body, TOOLS);
      if (reply == null) {
        response.writeHead(204);
        response.end();
        return;
      }
      const payload = JSON.stringify(reply);
      response.writeHead(200, { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) });
      response.end(payload);
    });
  });
  http.listen(0, "127.0.0.1", () => parentPort?.postMessage(/** @type {any} */ (http.address()).port));
  parentPort?.on("message", () => {
    http.close();
    server.close();
    parentPort?.close();
  });
}

async function main() {
  console.log("=== Example 04: Model Context Protocol (MCP) ===");
  const worker = new Worker(new URL(import.meta.url));
  const port = await new Promise((resolve, reject) => {
    worker.once("message", resolve);
    worker.once("error", reject);
  });
  let mcp = null;
  try {
    mcp = new McpClient({ url: `http://127.0.0.1:${port}/mcp` });
    const tools = /** @type {any[]} */ (await mcp.toolsAsync());
    console.log("Remote MCP tools:");
    for (const item of tools) console.log(`- ${item.name}: ${item.description}`);

    const direct = await mcp.callToolAsync("lookup_stock_price", { arguments: { symbol: "AAPL" } });
    console.log(`Direct MCP call: ${direct.text}`);

    const replies = [
      { tool_calls: [{ id: "call_2", name: "lookup_stock_price", arguments: { symbol: "GOOG" } }] },
      { content: "The MCP tool returned the GOOG quote." },
    ];

    const agent = new Agent({
      name: "stock_helper",
      instructions: "Use the supplied market tools to answer the user.",
      mcp_clients: [mcp],
      async_model_handler: async () => nextReply(replies),
    });
    const result = await agent.runAsync("Look up GOOG.");
    console.log(`Agent response: ${result.content}`);
  } finally {
    if (mcp !== null) await mcp.closeAsync();
    const exited = new Promise((resolve) => worker.once("exit", resolve));
    worker.postMessage("stop");
    await exited;
  }
}

if (isMainThread) {
  main().catch((error) => {
    console.error(error);
    process.exitCode = 1;
  });
} else {
  serveInWorker();
}
