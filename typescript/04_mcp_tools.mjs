/**
 * Example 04: serve and use Model Context Protocol (MCP) tools.
 *
 * The example serves two tools with an McpServer over a local HTTP endpoint (Rust validates
 * every request and builds every response), loads them back with an McpClient, calls one
 * directly, and then gives the same Rust-described tools to an agent backed by a scripted
 * host model. It runs without an API key.
 */
import { createServer } from "node:http";
import { IshClient, McpClient, McpServer, ModelHandler, ToolHandler } from "ish-harness";
import { nextReply } from "./helpers.mjs";

const PRICES = { AAPL: 224.5, GOOG: 178.3, MSFT: 418.2, TSLA: 250.1 };
const RATES = { USD: 1.0, EUR: 0.92, GBP: 0.77, JPY: 152.0 };

function lookupStockPrice(name, { symbol = "UNKNOWN" }) {
  const upper = String(symbol).toUpperCase();
  return `Ticker ${upper}: Price $${(PRICES[upper] ?? 100.0).toFixed(2)} USD (+1.45% today)`;
}

function calculateCurrencyExchange(name, { amount = 0.0, from_currency = "USD", to_currency = "EUR" }) {
  const source = String(from_currency).toUpperCase();
  const target = String(to_currency).toUpperCase();
  const converted = (Number(amount) / (RATES[source] ?? 1.0)) * (RATES[target] ?? 1.0);
  return `${Number(amount).toFixed(2)} ${source} = ${converted.toFixed(2)} ${target}`;
}

/** Registers both tools and returns the server with the handler for each registered name. */
async function buildServer(client) {
  const server = await McpServer.createAsync(client, { server_name: "sample-mcp-server", server_version: "1.0.0" });
  const handlers = {};
  /** @type {Array<[any, (name: string, args: any) => string]>} */
  const tools = [
    [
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
    ],
    [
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
    ],
  ];
  for (const [descriptor, handler] of tools) {
    const registered = await server.registerAsync({ kind: "tool", descriptor, has_handler: true });
    handlers[registered.handler] = ToolHandler.blocking(handler);
  }
  return { server, handlers };
}

function startHttp(server, handlers) {
  const http = createServer((request, response) => {
    const chunks = [];
    request.on("data", (chunk) => chunks.push(chunk));
    request.on("end", async () => {
      const body = JSON.parse(Buffer.concat(chunks).toString("utf8"));
      const reply = (await server.handleAsync({ request: body }, handlers)).response;
      if (reply === null) {
        response.writeHead(204);
        response.end();
        return;
      }
      const payload = JSON.stringify(reply);
      response.writeHead(200, { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) });
      response.end(payload);
    });
  });
  return new Promise((resolve) => http.listen(0, "127.0.0.1", () => resolve(http)));
}

async function main() {
  console.log("=== Example 04: Model Context Protocol (MCP) ===");
  const client = await IshClient.openAsync({});
  const { server, handlers: serverHandlers } = await buildServer(client);
  const http = await startHttp(server, serverHandlers);
  let mcp = null;
  try {
    mcp = await McpClient.createAsync(client, { url: `http://127.0.0.1:${http.address().port}/mcp` });
    const tools = (await mcp.agentToolsAsync({})).tools ?? [];
    console.log("Remote MCP tools:");
    for (const item of tools) console.log(`- ${item.name}: ${item.description}`);

    const direct = await mcp.callToolAsync({ name: "lookup_stock_price", arguments: { symbol: "AAPL" } });
    console.log(`Direct MCP call: ${direct.text}`);

    const replies = [
      { tool_calls: [{ id: "call_2", name: "lookup_stock_price", arguments: { symbol: "GOOG" } }] },
      { content: "The MCP tool returned the GOOG quote." },
    ];

    const request = {
      agent_name: "stock_helper",
      system_prompt: "Use the supplied market tools to answer the user.",
      user_prompt: "Look up GOOG.",
      tools,
    };
    const result = await client.agentRunAsync(request, { model: ModelHandler.asynchronous(async () => nextReply(replies)) });
    console.log(`Agent response: ${result.content}`);
  } finally {
    if (mcp !== null) await mcp.closeAsync();
    await new Promise((resolve) => http.close(resolve));
    server.close();
    await client.closeAsync();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
