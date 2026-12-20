"""Example 04: serve and use Model Context Protocol (MCP) tools.

The example serves two Tool values with an McpServer over a local HTTP endpoint (Rust validates
every request in McpServer.handle and builds every response), loads them back with an McpClient
(McpClient.tools), calls one directly (McpClient.call_tool), and then gives the same client to an
Agent (the mcp_clients member) backed by a scripted host model. It runs without an API key.
"""

import asyncio
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

from ish import Agent, McpClient, McpServer, Tool

PRICES = {"AAPL": 224.50, "GOOG": 178.30, "MSFT": 418.20, "TSLA": 250.10}
RATES = {"USD": 1.0, "EUR": 0.92, "GBP": 0.77, "JPY": 152.0}


def lookup_stock_price(arguments, cancellation):
    symbol = str(arguments.get("symbol", "UNKNOWN")).upper()
    return f"Ticker {symbol}: Price ${PRICES.get(symbol, 100.00):.2f} USD (+1.45% today)"


def calculate_currency_exchange(arguments, cancellation):
    amount = float(arguments.get("amount", 0.0))
    source = str(arguments.get("from_currency", "USD")).upper()
    target = str(arguments.get("to_currency", "EUR")).upper()
    converted = amount / RATES.get(source, 1.0) * RATES.get(target, 1.0)
    return f"{amount:.2f} {source} = {converted:.2f} {target}"


TOOLS = [
    Tool("lookup_stock_price", "Fetch the latest stock price and ticker statistics.", "symbol: string",
         lookup_stock_price),
    Tool("calculate_currency_exchange", "Convert an amount between two currencies.",
         "amount: number, from_currency: string, to_currency: string", calculate_currency_exchange),
]


def start_http(server: McpServer) -> HTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            response = server.handle(json.loads(body.decode("utf-8")), TOOLS)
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
    server = McpServer(server_name="sample-mcp-server", server_version="1.0.0")
    # The server's Rust handle is created by its first call; do it here, before the HTTP thread and the client both need it
    server.handle({"jsonrpc": "2.0", "id": 0, "method": "ping"}, TOOLS)
    http = start_http(server)
    mcp = McpClient(url=f"http://127.0.0.1:{http.server_port}/mcp")
    try:
        print("Remote MCP tools:")
        for item in mcp.tools():
            print(f"- {item['name']}: {item['description']}")

        direct = mcp.call_tool("lookup_stock_price", arguments={"symbol": "AAPL"})
        print(f"Direct MCP call: {direct}")

        replies = iter(
            [
                {"tool_calls": [{"id": "call_1", "name": "lookup_stock_price", "arguments": {"symbol": "GOOG"}}]},
                {"content": "The MCP tool returned the GOOG quote."},
            ]
        )

        async def reply(request, chunks):
            return next(replies)

        agent = Agent(
            name="stock_helper",
            instructions="Use the supplied market tools to answer the user.",
            mcp_clients=[mcp],
            async_model_handler=reply,
        )
        result = await agent.run_async("Look up GOOG.")
        print(f"Agent response: {result.content}")
    finally:
        mcp.close()
        http.shutdown()
        http.server_close()
        server.close()


if __name__ == "__main__":
    asyncio.run(main())
