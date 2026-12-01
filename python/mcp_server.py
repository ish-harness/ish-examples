"""A lightweight, self-contained MCP (Model Context Protocol) server for demonstration.

Supports both:
1. stdio mode (default): Read JSON-RPC over stdin/stdout.
2. HTTP mode: Run a remote HTTP MCP server endpoint via --http (default port 8085).
"""
import sys
import json
from http.server import HTTPServer, BaseHTTPRequestHandler
import argparse

TOOLS_CATALOG = [
    {
        "name": "lookup_stock_price",
        "description": "Fetch the latest stock price and ticker statistics.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "symbol": {"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}
            },
            "required": ["symbol"],
        },
    },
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
]

def handle_jsonrpc_request(req: dict) -> dict | None:
    """Process an MCP JSON-RPC 2.0 request and return the response."""
    method = req.get("method")
    req_id = req.get("id")

    if method == "initialize":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": "2024-11-05",
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "sample-mcp-server", "version": "1.0.0"},
            },
        }

    if method == "notifications/initialized":
        return None

    if method == "tools/list":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "tools": TOOLS_CATALOG,
            },
        }

    if method == "tools/call":
        params = req.get("params", {})
        name = params.get("name")
        args = params.get("arguments", {})

        if name == "lookup_stock_price":
            sym = str(args.get("symbol", "UNKNOWN")).upper()
            prices = {"AAPL": 224.50, "GOOG": 178.30, "MSFT": 418.20, "TSLA": 250.10}
            p = prices.get(sym, 100.00)
            result_text = f"Ticker {sym}: Price ${p:.2f} USD (+1.45% today)"
        elif name == "calculate_currency_exchange":
            amt = float(args.get("amount", 0.0))
            from_c = str(args.get("from_currency", "USD")).upper()
            to_c = str(args.get("to_currency", "EUR")).upper()
            rates = {"USD": 1.0, "EUR": 0.92, "GBP": 0.77, "JPY": 152.0}
            converted = (amt / rates.get(from_c, 1.0)) * rates.get(to_c, 1.0)
            result_text = f"{amt:.2f} {from_c} = {converted:.2f} {to_c}"
        else:
            result_text = f"Unknown tool: {name}"

        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "content": [{"type": "text", "text": result_text}]
            },
        }

    return {
        "jsonrpc": "2.0",
        "id": req_id,
        "error": {"code": -32601, "message": f"Method not found: {method}"},
    }

class MCPHTTPHandler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length)
        try:
            req = json.loads(body.decode("utf-8"))
            res = handle_jsonrpc_request(req)
            if res is not None:
                resp_bytes = json.dumps(res).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(resp_bytes)))
                self.end_headers()
                self.wfile.write(resp_bytes)
            else:
                self.send_response(204)
                self.end_headers()
        except Exception as e:
            err = {"jsonrpc": "2.0", "error": {"code": -32603, "message": str(e)}}
            resp_bytes = json.dumps(err).encode("utf-8")
            self.send_response(500)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(resp_bytes)))
            self.end_headers()
            self.wfile.write(resp_bytes)

    def log_message(self, format, *args):
        pass

def run_stdio():
    while True:
        line = sys.stdin.readline()
        if not line:
            break
        try:
            req = json.loads(line)
            res = handle_jsonrpc_request(req)
            if res is not None:
                sys.stdout.write(json.dumps(res) + "\n")
                sys.stdout.flush()
        except Exception:
            continue

def run_http(host: str, port: int):
    server = HTTPServer((host, port), MCPHTTPHandler)
    print(f"Remote MCP HTTP Server listening on http://{host}:{port}/mcp", flush=True)
    try:
        server.serve_forever()
    except BaseException:
        pass
    finally:
        server.server_close()

def main():
    parser = argparse.ArgumentParser(description="Sample MCP Server")
    parser.add_argument("--http", action="store_true", help="Run in remote HTTP server mode")
    parser.add_argument("--host", default="127.0.0.1", help="Host address for HTTP mode")
    parser.add_argument("--port", type=int, default=8085, help="Port for HTTP mode")
    args = parser.parse_args()

    if args.http:
        run_http(args.host, args.port)
    else:
        run_stdio()

if __name__ == "__main__":
    main()
