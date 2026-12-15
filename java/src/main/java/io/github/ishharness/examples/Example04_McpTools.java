package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.IshClient;
import io.github.ishharness.McpClient;
import io.github.ishharness.McpServer;
import io.github.ishharness.McpServerCreateRequest;
import io.github.ishharness.McpServerHandleRequest;
import io.github.ishharness.McpServerRegisterRequest;
import io.github.ishharness.McpTransportAgentToolsRequest;
import io.github.ishharness.McpTransportCallToolRequest;
import io.github.ishharness.McpTransportStartRequest;
import io.github.ishharness.ToolHandler;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Example 04: serve and use Model Context Protocol (MCP) tools.
 *
 * <p>The example serves two tools with an McpServer over a local HTTP endpoint (Rust validates every
 * request and builds every response), loads them back with an McpClient, calls one directly, and then
 * gives the same Rust-described tools to an agent backed by a scripted host model. It runs without an
 * API key.
 */
public final class Example04_McpTools {
    private static final Map<String, Double> PRICES = Map.of("AAPL", 224.50, "GOOG", 178.30, "MSFT", 418.20, "TSLA", 250.10);
    private static final Map<String, Double> RATES = Map.of("USD", 1.0, "EUR", 0.92, "GBP", 0.77, "JPY", 152.0);

    private static JsonNode lookupStockPrice(String name, JsonNode arguments) {
        String symbol = arguments.path("symbol").asText("UNKNOWN").toUpperCase(Locale.ROOT);
        return text(String.format(Locale.ROOT, "Ticker %s: Price $%.2f USD (+1.45%% today)", symbol, PRICES.getOrDefault(symbol, 100.00)));
    }

    private static JsonNode calculateCurrencyExchange(String name, JsonNode arguments) {
        double amount = arguments.path("amount").asDouble(0.0);
        String source = arguments.path("from_currency").asText("USD").toUpperCase(Locale.ROOT);
        String target = arguments.path("to_currency").asText("EUR").toUpperCase(Locale.ROOT);
        double converted = amount / RATES.getOrDefault(source, 1.0) * RATES.getOrDefault(target, 1.0);
        return text(String.format(Locale.ROOT, "%.2f %s = %.2f %s", amount, source, converted, target));
    }

    /** Registers one tool and keeps the handler for the name Rust gives it. */
    private static void register(McpServer server, Map<String, ToolHandler> handlers, String descriptor, ToolHandler handler) {
        var registered = server.register(new McpServerRegisterRequest()
            .withKind("tool").withDescriptor(node(object(descriptor))).withHasHandler(true));
        handlers.put(registered.handler(), handler);
    }

    private static HttpServer startHttp(McpServer server, Map<String, ToolHandler> handlers) throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            try (exchange) {
                JsonNode body = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                var response = server.handle(new McpServerHandleRequest().withRequest(body), handlers, null).response();
                if (response.isEmpty()) {
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                byte[] payload = MAPPER.writeValueAsBytes(response.get());
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            } catch (Exception e) {
                exchange.sendResponseHeaders(500, -1);
            }
        });
        http.start();
        return http;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 04: Model Context Protocol (MCP) ===");
        try (IshClient client = IshClient.open(new ClientOptions());
             McpServer server = McpServer.create(client, new McpServerCreateRequest()
                 .withServerName("sample-mcp-server").withServerVersion("1.0.0"))) {
            Map<String, ToolHandler> handlers = new HashMap<>();
            register(server, handlers, """
                {"name": "lookup_stock_price",
                 "description": "Fetch the latest stock price and ticker statistics.",
                 "inputSchema": {"type": "object",
                   "properties": {"symbol": {"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
                   "required": ["symbol"]}}""",
                ToolHandler.blocking((name, arguments, cancel) -> lookupStockPrice(name, arguments)));
            register(server, handlers, """
                {"name": "calculate_currency_exchange",
                 "description": "Convert an amount between two currencies.",
                 "inputSchema": {"type": "object",
                   "properties": {
                     "amount": {"type": "number", "description": "Amount to convert"},
                     "from_currency": {"type": "string", "description": "Base currency code (e.g. USD)"},
                     "to_currency": {"type": "string", "description": "Target currency code (e.g. EUR)"}},
                   "required": ["amount", "from_currency", "to_currency"]}}""",
                ToolHandler.blocking((name, arguments, cancel) -> calculateCurrencyExchange(name, arguments)));

            HttpServer http = startHttp(server, handlers);
            try (McpClient mcp = McpClient.create(client,
                new McpTransportStartRequest().withUrl("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp"))) {
                var tools = mcp.agentTools(new McpTransportAgentToolsRequest()).tools();
                System.out.println("Remote MCP tools:");
                for (var item : tools) {
                    System.out.println("- " + item.name() + ": " + item.description());
                }

                var direct = mcp.callTool(new McpTransportCallToolRequest()
                    .withName("lookup_stock_price").withArguments(object("{\"symbol\": \"AAPL\"}")));
                System.out.println("Direct MCP call: " + direct.text());

                var model = scripted(
                    calls(call("lookup_stock_price", Map.of("symbol", "GOOG"))),
                    reply("The MCP tool returned the GOOG quote."));
                AgentRunRequest request = new AgentRunRequest()
                    .withAgentName("stock_helper")
                    .withSystemPrompt("Use the supplied market tools to answer the user.")
                    .withUserPrompt("Look up GOOG.")
                    .withTools(tools.stream().map(Helpers::descriptor).toList());
                var result = client.agentRun(request, new AgentHandlers().withModel(model), null);
                System.out.println("Agent response: " + result.content());
            } finally {
                http.stop(0);
            }
        }
    }
}
