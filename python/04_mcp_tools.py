"""Example 04: serve and use Model Context Protocol (MCP) tools.

The example serves two tools with ish.McpServer over a local HTTP endpoint (Rust validates
every request and builds every response), loads them back with McpClient, calls one
directly, and then gives the same Rust-described tools to an Agent backed by a scripted
HostModelProvider. It runs without an API key.
"""

import asyncio
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

from ish import Agent, AgentRequest, HostModelProvider, McpClient, McpServer, ModelResponse, ToolCall

PRICES = {"AAPL": 224.50, "GOOG": 178.30, "MSFT": 418.20, "TSLA": 250.10}
RATES = {"USD": 1.0, "EUR": 0.92, "GBP": 0.77, "JPY": 152.0}


def lookup_stock_price(arguments: dict) -> str:
    symbol = str(arguments.get("symbol", "UNKNOWN")).upper()
    return f"Ticker {symbol}: Price ${PRICES.get(symbol, 100.00):.2f} USD (+1.45% today)"


def calculate_currency_exchange(arguments: dict) -> str:
    amount = float(arguments.get("amount", 0.0))
    source = str(arguments.get("from_currency", "USD")).upper()
    target = str(arguments.get("to_currency", "EUR")).upper()
    converted = amount / RATES.get(source, 1.0) * RATES.get(target, 1.0)
    return f"{amount:.2f} {source} = {converted:.2f} {target}"


def build_server() -> McpServer:
    server = McpServer("sample-mcp-server", "1.0.0")
    server.add_tool(
        {
            "name": "lookup_stock_price",
            "description": "Fetch the latest stock price and ticker statistics.",
            "inputSchema": {
                "type": "object",
                "properties": {"symbol": {"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
                "required": ["symbol"],
            },
        },
        lookup_stock_price,
    )
    server.add_tool(
        {
            "name": "calculate_currency_exchange",
            "description": "Convert an amount between two currencies.",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "amount": {"type": "number", "description": "Amount to convert"},
                    "from_currency": {"type": "string", "description": "Base currency code (e.g. USD)"},
                    "to_currency": {"type": "string", "description": "Target currency code (e.g. EUR)"},
                },
                "required": ["amount", "from_currency", "to_currency"],
            },
        },
        calculate_currency_exchange,
    )
    return server


def start_http(server: McpServer) -> HTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            response = server.handle_request(body.decode("utf-8"))
            if response is None:
                self.send_response(204)
                self.end_headers()
                return
            payload = json.dumps(response).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

        def log_message(self, format, *args):
            pass

    http = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=http.serve_forever, daemon=True).start()
    return http


async def main() -> None:
    print("=== Example 04: Model Context Protocol (MCP) ===")
    server = build_server()
    http = start_http(server)
    mcp = None
    try:
        mcp = McpClient(url=f"http://127.0.0.1:{http.server_port}/mcp")
        tools = mcp.agent_tools()
        print("Remote MCP tools:")
        for item in tools:
            print(f"- {item.name}: {item.description}")

        print(f"Direct MCP call: {mcp.call_tool('lookup_stock_price', arguments={'symbol': 'AAPL'})}")

        model_responses = iter(
            [
                ModelResponse(tool_calls=[ToolCall(name="lookup_stock_price", arguments={"symbol": "GOOG"})]),
                ModelResponse(content="The MCP tool returned the GOOG quote."),
            ]
        )
        agent = Agent(request=AgentRequest(
            agent_name="stock_helper",
            model_provider=HostModelProvider(lambda _request: next(model_responses)),
            instructions="Use the supplied market tools to answer the user.",
            tools=tools,
        ))
        result = await agent.run_async("Look up GOOG.")
        print(f"Agent response: {result.content}")
    finally:
        if mcp is not None:
            mcp.close()
        http.shutdown()
        http.server_close()


if __name__ == "__main__":
    asyncio.run(main())
