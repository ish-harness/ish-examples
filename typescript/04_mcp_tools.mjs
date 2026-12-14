/**
 * Example 04: serve and use Model Context Protocol (MCP) tools.
 *
 * The example serves two tools with McpServer over a local HTTP endpoint (Rust validates
 * every request and builds every response), loads them back with McpClient, calls one
 * directly, and then gives the same Rust-described tools to an Agent backed by a scripted
 * HostModelProvider. It runs without an API key.
 */
import { createServer } from "node:http";
import { isMainThread, parentPort, Worker } from "node:worker_threads";
import { Agent, HostModelProvider, IshClient, McpClient, McpServer } from "ish-harness";
import { scriptedResponses } from "./helpers.mjs";

const PRICES = { AAPL: 224.5, GOOG: 178.3, MSFT: 418.2, TSLA: 250.1 };
const RATES = { USD: 1.0, EUR: 0.92, GBP: 0.77, JPY: 152.0 };

const lookupStockPrice = ({ symbol = "UNKNOWN" }) => {
  const upper = String(symbol).toUpperCase();
  return `Ticker ${upper}: Price $${(PRICES[upper] ?? 100.0).toFixed(2)} USD (+1.45% today)`;
};

const calculateCurrencyExchange = ({ amount = 0, from_currency = "USD", to_currency = "EUR" }) => {
  const source = String(from_currency).toUpperCase();
  const target = String(to_currency).toUpperCase();
  const converted = (Number(amount) / (RATES[source] ?? 1.0)) * (RATES[target] ?? 1.0);
  return `${Number(amount).toFixed(2)} ${source} = ${converted.toFixed(2)} ${target}`;
};

function buildServer(ish) {
  const server = new McpServer(ish, "sample-mcp-server", "1.0.0");
  server.addTool(
    {
      name: "lookup_stock_price",
      description: "Fetch the latest stock price and ticker statistics.",
      inputSchema: {
        type: "object",
        properties: { symbol: { type: "string", description: "Stock ticker symbol (e.g. AAPL, GOOG)" } },
        required: ["symbol"],
      },
    },
    lookupStockPrice,
  );
  server.addTool(
    {
      name: "calculate_currency_exchange",
      description: "Convert an amount between two currencies.",
      inputSchema: {
        type: "object",
        properties: {
          amount: { type: "number", description: "Amount to convert" },
          from_currency: { type: "string", description: "Base currency code (e.g. USD)" },
          to_currency: { type: "string", description: "Target currency code (e.g. EUR)" },
        },
        required: ["amount", "from_currency", "to_currency"],
      },
    },
    calculateCurrencyExchange,
  );
  return server;
}

function startHttp(server) {
  const http = createServer((request, response) => {
    const chunks = [];
    request.on("data", (chunk) => chunks.push(chunk));
    request.on("end", async () => {
      const reply = await server.handleRequestAsync(Buffer.concat(chunks).toString("utf8"));
      if (reply === null || reply === undefined) {
        response.writeHead(204).end();
        return;
      }
      const payload = JSON.stringify(reply);
      response.writeHead(200, { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) });
      response.end(payload);
    });
  });
  return new Promise((resolve) => http.listen(0, "127.0.0.1", () => resolve(http)));
}

// The McpClient constructor blocks the calling thread while it connects, so the HTTP endpoint is served from a
// worker thread (the same file, with its own IshClient) and reports its port back.
async function runServerThread() {
  const ish = new IshClient();
  const http = await startHttp(buildServer(ish));
  parentPort.postMessage({ port: http.address().port });
  parentPort.on("message", (message) => {
    if (message === "stop") http.close(() => { ish.close(); process.exit(0); });
  });
}

async function main() {
  console.log("=== Example 04: Model Context Protocol (MCP) ===");
  const ish = new IshClient();
  const worker = new Worker(new URL(import.meta.url));
  const { port } = await new Promise((resolve, reject) => {
    worker.once("message", resolve);
    worker.once("error", reject);
  });
  let mcp;
  try {
    mcp = new McpClient(ish, { url: `http://127.0.0.1:${port}/mcp` });
    const tools = mcp.agentTools();
    console.log("Remote MCP tools:");
    for (const item of tools) console.log(`- ${item.name}: ${item.description}`);

    console.log(`Direct MCP call: ${mcp.callTool({ name: "lookup_stock_price", arguments: { symbol: "AAPL" } })}`);

    const agent = new Agent(ish, {
      agent_name: "stock_helper",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "lookup_stock_price", arguments: { symbol: "GOOG" } }] },
        { content: "The MCP tool returned the GOOG quote." },
      )),
      instructions: "Use the supplied market tools to answer the user.",
      tools,
    });
    const result = await agent.runAsync("Look up GOOG.");
    console.log(`Agent response: ${result.content}`);
  } finally {
    mcp?.close();
    worker.postMessage("stop");
    await new Promise((resolve) => worker.once("exit", resolve));
    ish.close();
  }
}

(isMainThread ? main() : runServerThread()).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
