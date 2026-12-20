using System;
using System.Collections.Generic;
using System.Globalization;
using System.Net;
using System.IO;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 04: Model Context Protocol (MCP). An <see cref="McpServer"/> serves two <see cref="Tool"/> values over a local
/// HTTP endpoint (Rust validates every request and builds every response), an <see cref="McpClient"/> lists and calls them,
/// and an <see cref="Agent"/> uses the same client through its McpClients member.
/// </summary>
public static class Example04_McpTools
{
    private static readonly Dictionary<string, double> Prices = new() { ["AAPL"] = 224.50, ["GOOG"] = 178.30, ["MSFT"] = 418.20, ["TSLA"] = 250.10 };
    private static readonly Dictionary<string, double> Rates = new() { ["USD"] = 1.0, ["EUR"] = 0.92, ["GBP"] = 0.77, ["JPY"] = 152.0 };

    private static readonly Tool[] Tools =
    [
        new Tool("lookup_stock_price", "Fetch the latest stock price and ticker statistics.", "symbol: string", (arguments, _) =>
        {
            var symbol = (arguments["symbol"]?.ToString() ?? "UNKNOWN").ToUpperInvariant();
            return $"Ticker {symbol}: Price ${(Prices.TryGetValue(symbol, out var price) ? price : 100.00).ToString("F2", CultureInfo.InvariantCulture)} USD (+1.45% today)";
        }),
        new Tool("calculate_currency_exchange", "Convert an amount between two currencies.",
            "amount: number, from_currency: string, to_currency: string", (arguments, _) =>
        {
            var amount = arguments["amount"] is { } a ? (double)a : 0.0;
            var source = (arguments["from_currency"]?.ToString() ?? "USD").ToUpperInvariant();
            var target = (arguments["to_currency"]?.ToString() ?? "EUR").ToUpperInvariant();
            double Rate(string code) => Rates.TryGetValue(code, out var r) ? r : 1.0;
            return string.Create(CultureInfo.InvariantCulture, $"{amount:F2} {source} = {amount / Rate(source) * Rate(target):F2} {target}");
        }),
    ];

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
                using var reader = new StreamReader(context.Request.InputStream, Encoding.UTF8);
                var body = JsonSerializer.Deserialize<JsonElement>(await reader.ReadToEndAsync());
                var response = Json(await server.HandleAsync(body, [.. Tools]));
                if (response is null)
                {
                    context.Response.StatusCode = 204;
                }
                else
                {
                    var payload = Encoding.UTF8.GetBytes(response.ToJsonString());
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
        using var server = new McpServer { ServerName = "sample-mcp-server", ServerVersion = "1.0.0" };
        var (listener, url) = ServeMcp(server);
        try
        {
            using var mcp = new McpClient { Url = url };
            Console.WriteLine("Remote MCP tools:");
            foreach (var item in await mcp.ToolsAsync())
            {
                var tool = Json(item)!;
                Console.WriteLine($"- {(string?)tool["name"]}: {(string?)tool["description"]}");
            }

            var direct = await mcp.CallToolAsync("lookup_stock_price", arguments: new JsonObject { ["symbol"] = "AAPL" });
            Console.WriteLine($"Direct MCP call: {direct}");

            var model = Scripted(
                Calls(Call("call_1", "lookup_stock_price", new { symbol = "GOOG" })),
                Reply("The MCP tool returned the GOOG quote."));
            var agent = new Agent
            {
                Name = "stock_helper",
                Instructions = "Use the supplied market tools to answer the user.",
                McpClients = [mcp],
                ModelHandler = (_, _) => model(),
            };
            var result = await agent.RunAsync("Look up GOOG.");
            Console.WriteLine($"Agent response: {result.Content}");
        }
        finally
        {
            listener.Stop();
            listener.Close();
        }
    }
}
