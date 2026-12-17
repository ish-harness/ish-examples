using System;
using System.Collections.Generic;
using System.Globalization;
using System.Net;
using System.IO;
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

    /// <summary>Registers both tools and returns the server with the handler for each registered name.</summary>
    private static (McpServer Server, Dictionary<string, ToolHandler> Handlers) BuildServer(IshClient client)
    {
        var server = McpServer.Create(client, new McpServerCreateRequest { ServerName = "sample-mcp-server", ServerVersion = "1.0.0" });
        var handlers = new Dictionary<string, ToolHandler>();
        var tools = new (object Descriptor, Func<JsonElement, string> Function)[]
        {
            (new
            {
                name = "lookup_stock_price",
                description = "Fetch the latest stock price and ticker statistics.",
                inputSchema = new
                {
                    type = "object",
                    properties = new { symbol = new { type = "string", description = "Stock ticker symbol (e.g. AAPL, GOOG)" } },
                    required = new[] { "symbol" },
                },
            }, LookupStockPrice),
            (new
            {
                name = "calculate_currency_exchange",
                description = "Convert an amount between two currencies.",
                inputSchema = new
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
            }, CalculateCurrencyExchange),
        };
        foreach (var (descriptor, function) in tools)
        {
            var registered = server.Register(new McpServerRegisterRequest { Kind = "tool", Descriptor = JsonSerializer.SerializeToElement(descriptor), HasHandler = true });
            handlers[registered.Handler ?? throw new InvalidOperationException("handler missing")] = ToolHandler.Blocking((_, arguments, _) => JsonSerializer.SerializeToElement(function(arguments)));
        }
        return (server, handlers);
    }

    /// <summary>Serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response.</summary>
    private static (HttpListener Listener, string Url) ServeMcp(McpServer server, Dictionary<string, ToolHandler> handlers)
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
                var response = (await server.HandleAsync(new McpServerHandleRequest { Request = body }, handlers)).Response;
                if (response is null)
                {
                    context.Response.StatusCode = 204;
                }
                else
                {
                    var payload = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(response));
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
        using var client = await IshClient.OpenAsync(new ClientOptions());
        var (server, serverHandlers) = BuildServer(client);
        var (listener, url) = ServeMcp(server, serverHandlers);
        try
        {
            using var mcp = await McpClient.CreateAsync(client, new McpTransportStartRequest { Url = url });
            var tools = (await mcp.AgentToolsAsync(new McpTransportAgentToolsRequest())).Tools ?? [];
            Console.WriteLine("Remote MCP tools:");
            foreach (var item in tools) Console.WriteLine($"- {item.Name}: {item.Description}");

            var direct = await mcp.CallToolAsync(new McpTransportCallToolRequest
            {
                Name = "lookup_stock_price",
                Arguments = JsonSerializer.SerializeToElement(new { symbol = "AAPL" }),
            });
            Console.WriteLine($"Direct MCP call: {direct.Text}");

            var request = new AgentRunRequest
            {
                AgentName = "stock_helper",
                SystemPrompt = "Use the supplied market tools to answer the user.",
                UserPrompt = "Look up GOOG.",
                Tools = tools,
            };
            var model = Scripted(
                Calls(Call("call_1", "lookup_stock_price", new { symbol = "GOOG" })),
                Reply("The MCP tool returned the GOOG quote."));
            var result = await client.AgentRunAsync(request, new AgentHandlers { Model = model });
            Console.WriteLine($"Agent response: {result.Content}");
        }
        finally
        {
            listener.Stop();
            listener.Close();
            server.Close();
        }
    }
}
