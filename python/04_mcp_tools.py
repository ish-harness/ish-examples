"""Example 04: serve and use Model Context Protocol (MCP) tools.

The example serves two tools with an McpServer over a local HTTP endpoint (Rust validates
every request and builds every response), loads them back with an McpClient, calls one
directly, and then gives the same Rust-described tools to an agent backed by a scripted
host model. It runs without an API key.
"""

import asyncio
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    IshClient,
    McpClient,
    McpServer,
    McpServerCreateRequest,
    McpServerHandleRequest,
    McpServerRegisterRequest,
    McpTransportAgentToolsRequest,
    McpTransportCallToolRequest,
    McpTransportStartRequest,
    ModelHandler,
    ModelResponse,
    ToolCall,
    ToolHandler,
)

PRICES = {"AAPL": 224.50, "GOOG": 178.30, "MSFT": 418.20, "TSLA": 250.10}
RATES = {"USD": 1.0, "EUR": 0.92, "GBP": 0.77, "JPY": 152.0}


def lookup_stock_price(name, arguments, cancellation):
    symbol = str(arguments.get("symbol", "UNKNOWN")).upper()
    return f"Ticker {symbol}: Price ${PRICES.get(symbol, 100.00):.2f} USD (+1.45% today)"


def calculate_currency_exchange(name, arguments, cancellation):
    amount = float(arguments.get("amount", 0.0))
    source = str(arguments.get("from_currency", "USD")).upper()
    target = str(arguments.get("to_currency", "EUR")).upper()
    converted = amount / RATES.get(source, 1.0) * RATES.get(target, 1.0)
    return f"{amount:.2f} {source} = {converted:.2f} {target}"


def build_server(client: IshClient):
    """Registers both tools and returns the server with the handler for each registered name."""
    server = McpServer.create(client, McpServerCreateRequest(server_name="sample-mcp-server", server_version="1.0.0"))
    handlers = {}
    tools = [
        (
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
        ),
        (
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
        ),
    ]
    for descriptor, function in tools:
        registered = server.register(
            McpServerRegisterRequest(kind="tool", descriptor=descriptor, has_handler=True))
        handlers[registered.handler] = ToolHandler.blocking(function)
    return server, handlers


def start_http(server: McpServer, handlers) -> HTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            response = server.handle(
                McpServerHandleRequest(request=json.loads(body.decode("utf-8"))), handlers).response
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
    client = await IshClient.open_async(ClientOptions())
    server, server_handlers = build_server(client)
    http = start_http(server, server_handlers)
    mcp = None
    try:
        mcp = await McpClient.create_async(
            client, McpTransportStartRequest(url=f"http://127.0.0.1:{http.server_port}/mcp"))
        tools = (await mcp.agent_tools_async(McpTransportAgentToolsRequest())).tools or []
        print("Remote MCP tools:")
        for item in tools:
            print(f"- {item.name}: {item.description}")

        direct = await mcp.call_tool_async(McpTransportCallToolRequest(
            name="lookup_stock_price", arguments={"symbol": "AAPL"}))
        print(f"Direct MCP call: {direct.text}")

        replies = iter(
            [
                ModelResponse(tool_calls=[ToolCall(id="call_1", name="lookup_stock_price", arguments={"symbol": "GOOG"})]),
                ModelResponse(content="The MCP tool returned the GOOG quote."),
            ]
        )

        async def reply(request, chunks, cancellation):
            return next(replies)

        request = AgentRunRequest(
            agent_name="stock_helper",
            system_prompt="Use the supplied market tools to answer the user.",
            user_prompt="Look up GOOG.",
            tools=tools,
        )
        result = await client.agent_run_async(request, AgentHandlers(model=ModelHandler.asynchronous(reply)))
        print(f"Agent response: {result.content}")
    finally:
        if mcp is not None:
            await mcp.close_async()
        http.shutdown()
        http.server_close()
        server.close()
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
