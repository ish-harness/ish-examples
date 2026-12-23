package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Example 04: serve and use Model Context Protocol (MCP) tools.
 *
 * <p>The example serves two tools (plain functions) with an McpServer over a local HTTP endpoint (Rust
 * validates every request and builds every response), lists them back with an McpClient, calls one
 * directly, and then gives the same client to an agent (a member of the agent, so Rust adds its tools)
 * backed by a scripted host model. It runs without an API key.
 */
public final class Example04_McpTools {
    private static final Map<String, Double> PRICES = Map.of("AAPL", 224.50, "GOOG", 178.30, "MSFT", 418.20, "TSLA", 250.10);
    private static final Map<String, Double> RATES = Map.of("USD", 1.0, "EUR", 0.92, "GBP", 0.77, "JPY", 152.0);

    static Object lookupStockPrice(ObjectNode arguments, Cancellation cancellation) {
        String symbol = arguments.path("symbol").asText("UNKNOWN").toUpperCase(Locale.ROOT);
        return String.format(Locale.ROOT, "Ticker %s: Price $%.2f USD (+1.45%% today)", symbol, PRICES.getOrDefault(symbol, 100.00));
    }

    static Object calculateCurrencyExchange(ObjectNode arguments, Cancellation cancellation) {
        double amount = arguments.path("amount").asDouble(0.0);
        String source = arguments.path("from_currency").asText("USD").toUpperCase(Locale.ROOT);
        String target = arguments.path("to_currency").asText("EUR").toUpperCase(Locale.ROOT);
        double converted = amount / RATES.getOrDefault(source, 1.0) * RATES.getOrDefault(target, 1.0);
        return String.format(Locale.ROOT, "%.2f %s = %.2f %s", amount, source, converted, target);
    }

    private static final List<Tool> TOOLS = List.of(
        new Tool("lookup_stock_price", "Fetch the latest stock price and ticker statistics.", "symbol: string",
            Example04_McpTools::lookupStockPrice),
        new Tool("calculate_currency_exchange", "Convert an amount between two currencies.",
            "amount: number, from_currency: string, to_currency: string", Example04_McpTools::calculateCurrencyExchange));

    private static HttpServer startHttp(McpServer server) throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            try (exchange) {
                JsonNode body = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                Object response = server.handle(body, TOOLS);
                if (response == null) {
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                byte[] payload = MAPPER.writeValueAsBytes(response);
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
        try (McpServer server = new McpServer(new McpServerOptions().withServerName("sample-mcp-server").withServerVersion("1.0.0"))) {
            HttpServer http = startHttp(server);
            try (McpClient mcp = new McpClient(new McpClientOptions().withUrl("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp"))) {
                System.out.println("Remote MCP tools:");
                for (JsonNode item : node(mcp.tools())) {
                    System.out.println("- " + item.path("name").asText() + ": " + item.path("description").asText());
                }

                var direct = mcp.callTool("lookup_stock_price",
                    new McpTransportCallToolRequest().withArguments(node(Map.of("symbol", "AAPL"))));
                System.out.println("Direct MCP call: " + direct.getText());

                var model = scripted(
                    calls(call("call_1", "lookup_stock_price", Map.of("symbol", "GOOG"))),
                    reply("The MCP tool returned the GOOG quote."));
                var agent = new Agent()
                    .withName("stock_helper")
                    .withInstructions("Use the supplied market tools to answer the user.")
                    .withMcpClients(List.of(mcp))
                    .withModelHandler(model::answer);
                var result = agent.run("Look up GOOG.");
                System.out.println("Agent response: " + result.getContent());
            } finally {
                http.stop(0);
            }
        }
    }
}
