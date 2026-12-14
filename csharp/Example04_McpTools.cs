using System;
using System.Collections.Generic;
using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example04_McpTools
{
    private static readonly Dictionary<string, double> Prices = new() { ["AAPL"] = 224.50, ["GOOG"] = 178.30, ["MSFT"] = 418.20, ["TSLA"] = 250.10 };
    private static readonly Dictionary<string, double> Rates = new() { ["USD"] = 1.0, ["EUR"] = 0.92, ["GBP"] = 0.77, ["JPY"] = 152.0 };

    private static string LookupStockPrice(JsonElement arguments)
    {
        var symbol = (arguments.TryGetProperty("symbol", out var s) ? s.ToString() : "UNKNOWN").ToUpperInvariant();
        return $"Ticker {symbol}: Price ${(Prices.TryGetValue(symbol, out var price) ? price : 100.00).ToString("F2", CultureInfo.InvariantCulture)} USD (+1.45% today)";
    }

    private static string CalculateCurrencyExchange(JsonElement arguments)
    {
        var amount = arguments.TryGetProperty("amount", out var a) ? a.GetDouble() : 0.0;
        var source = (arguments.TryGetProperty("from_currency", out var f) ? f.ToString() : "USD").ToUpperInvariant();
        var target = (arguments.TryGetProperty("to_currency", out var t) ? t.ToString() : "EUR").ToUpperInvariant();
        double Rate(string code) => Rates.TryGetValue(code, out var r) ? r : 1.0;
        return string.Create(CultureInfo.InvariantCulture, $"{amount:F2} {source} = {amount / Rate(source) * Rate(target):F2} {target}");
    }

    private static McpServer BuildServer(IshClient ish)
    {
        var server = new McpServer(ish, "sample-mcp-server", "1.0.0");
        server.AddTool(new Dictionary<string, object?>
        {
            ["name"] = "lookup_stock_price",
            ["description"] = "Fetch the latest stock price and ticker statistics.",
            ["inputSchema"] = new
            {
                type = "object",
                properties = new { symbol = new { type = "string", description = "Stock ticker symbol (e.g. AAPL, GOOG)" } },
                required = new[] { "symbol" },
            },
        }, (arguments, _) => ValueTask.FromResult<object?>(LookupStockPrice(arguments)));
        server.AddTool(new Dictionary<string, object?>
        {
            ["name"] = "calculate_currency_exchange",
            ["description"] = "Convert an amount between two currencies.",
            ["inputSchema"] = new
            {
                type = "object",
                properties = new
                {
                    amount = new { type = "number", description = "Amount to convert" },
                    from_currency = new { type = "string", description = "Base currency code (e.g. USD)" },
                    to_currency = new { type = "string", description = "Target currency code (e.g. EUR)" },
                },
                required = new[] { "amount", "from_currency", "to_currency" },
            },
        }, (arguments, _) => ValueTask.FromResult<object?>(CalculateCurrencyExchange(arguments)));
        return server;
    }

    /// <summary>Serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response.</summary>
    private static (HttpListener Listener, string Url) ServeMcp(McpServer server)
    {
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();
        var listener = new HttpListener();
        listener.Prefixes.Add($"http://127.0.0.1:{port}/");
        listener.Start();
        _ = Task.Run(async () =>
        {
            while (listener.IsListening)
            {
                HttpListenerContext context;
                try { context = await listener.GetContextAsync(); } catch { return; }
                using var reader = new System.IO.StreamReader(context.Request.InputStream, Encoding.UTF8);
                var reply = await server.HandleRequestAsync(await reader.ReadToEndAsync());
                if (reply is null)
                {
                    context.Response.StatusCode = 204;
                }
                else
                {
                    var payload = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(reply));
                    context.Response.ContentType = "application/json";
                    await context.Response.OutputStream.WriteAsync(payload);
                }
                context.Response.Close();
            }
        });
        return (listener, $"http://127.0.0.1:{port}/mcp");
    }

    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 04: Model Context Protocol (MCP) ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var server = BuildServer(ish);
        var (listener, url) = ServeMcp(server);
        try
        {
            using var mcp = new McpClient(ish, new McpTransportStartRequest { Url = url });
            var descriptors = mcp.AgentTools();
            Console.WriteLine("Remote MCP tools:");
            foreach (var item in descriptors) Console.WriteLine($"- {item.Name}: {item.Description}");
            var tools = Tool.FromDescriptors(descriptors);

            Console.WriteLine($"Direct MCP call: {mcp.CallTool(new McpTransportCallToolRequest { Name = "lookup_stock_price", Arguments = new Dictionary<string, object?> { ["symbol"] = "AAPL" } })}");

            var agent = new Agent(ish, new AgentRequest
            {
                AgentName = "stock_helper",
                ModelProvider = Scripted(
                    Calls(Call("call_1", "lookup_stock_price", new { symbol = "GOOG" })),
                    Reply("The MCP tool returned the GOOG quote.")),
                Instructions = "Use the supplied market tools to answer the user.",
                Tools = tools,
            });
            var result = await agent.RunAsync("Look up GOOG.");
            Console.WriteLine($"Agent response: {result.GetProperty("content").GetString()}");
        }
        finally
        {
            listener.Stop();
            listener.Close();
        }
    }
}
