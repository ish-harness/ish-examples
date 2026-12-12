"""Example 04: discover and use remote Model Context Protocol tools.

The example starts a local MCP HTTP server, loads its tools, calls one directly,
and then gives the same Rust-described tools to an Agent backed by MockModel.
It runs without an API key.
"""

import asyncio
import threading
from http.server import HTTPServer
from pathlib import Path
import sys

from ish import Agent, HostModelProvider, ModelResponse, ToolCall, McpToolSet

sys.path.insert(0, str(Path(__file__).parent))
from mcp_server import MCPHTTPHandler


def start_mcp_server(host: str = "127.0.0.1", port: int = 8085) -> HTTPServer:
    server = HTTPServer((host, port), MCPHTTPHandler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


async def main() -> None:
    server = start_mcp_server()
    agent = None
    tool_set = None
    try:
        url = f"http://127.0.0.1:{server.server_port}/mcp"
        tool_set = McpToolSet(url=url)
        tools = tool_set.tools()
        print("Remote MCP tools:")
        for item in tools:
            print(f"- {item.name}: {item.description}")

        lookup = next(item for item in tools if item.name == "lookup_stock_price")
        direct_result = await lookup(symbol="AAPL")
        print(f"Direct MCP call: {direct_result}")

        model_responses = iter(
            [
                ModelResponse(
                    tool_calls=[
                        ToolCall(
                            name="lookup_stock_price",
                            arguments={"symbol": "GOOG"},
                        )
                    ]
                ),
                ModelResponse(content="The MCP tool returned the GOOG quote."),
            ]
        )
        agent = Agent(
            name="stock_helper",
            model=HostModelProvider(lambda _request: next(model_responses)),
            instructions="Use the supplied market tools to answer the user.",
            tools=tools,
        )
        result = await agent.run_async("Look up GOOG.")
        print(f"Agent response: {result.content}")
    finally:
        if agent is not None:
            agent.close()
        if tool_set is not None:
            tool_set.close()
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    asyncio.run(main())
