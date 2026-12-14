package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.IshClient;
import io.github.ishharness.McpClient;
import io.github.ishharness.McpServer;
import io.github.ishharness.McpTransportAgentToolsResponseToolsItem;
import io.github.ishharness.McpTransportCallToolRequest;
import io.github.ishharness.McpTransportStartRequest;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Example04_McpTools {
    private static final Map<String, Double> PRICES = Map.of("AAPL", 224.50, "GOOG", 178.30, "MSFT", 418.20, "TSLA", 250.10);
    private static final Map<String, Double> RATES = Map.of("USD", 1.0, "EUR", 0.92, "GBP", 0.77, "JPY", 152.0);

    private static String lookupStockPrice(Map<String, Object> arguments) {
        String symbol = String.valueOf(arguments.getOrDefault("symbol", "UNKNOWN")).toUpperCase(Locale.ROOT);
        return String.format(Locale.ROOT, "Ticker %s: Price $%.2f USD (+1.45%% today)", symbol, PRICES.getOrDefault(symbol, 100.00));
    }

    private static String calculateCurrencyExchange(Map<String, Object> arguments) {
        double amount = arguments.get("amount") instanceof Number n ? n.doubleValue() : 0.0;
        String source = String.valueOf(arguments.getOrDefault("from_currency", "USD")).toUpperCase(Locale.ROOT);
        String target = String.valueOf(arguments.getOrDefault("to_currency", "EUR")).toUpperCase(Locale.ROOT);
        double converted = amount / RATES.getOrDefault(source, 1.0) * RATES.getOrDefault(target, 1.0);
        return String.format(Locale.ROOT, "%.2f %s = %.2f %s", amount, source, converted, target);
    }

    private static McpServer buildServer(IshClient ish) {
        McpServer server = new McpServer(ish, "sample-mcp-server", "1.0.0");
        server.addTool(Map.of(
            "name", "lookup_stock_price",
            "description", "Fetch the latest stock price and ticker statistics.",
            "inputSchema", Map.of(
                "type", "object",
                "properties", Map.of("symbol", Map.of("type", "string", "description", "Stock ticker symbol (e.g. AAPL, GOOG)")),
                "required", List.of("symbol"))),
            Example04_McpTools::lookupStockPrice);
        server.addTool(Map.of(
            "name", "calculate_currency_exchange",
            "description", "Convert an amount between two currencies.",
            "inputSchema", Map.of(
                "type", "object",
                "properties", Map.of(
                    "amount", Map.of("type", "number", "description", "Amount to convert"),
                    "from_currency", Map.of("type", "string", "description", "Base currency code (e.g. USD)"),
                    "to_currency", Map.of("type", "string", "description", "Target currency code (e.g. EUR)")),
                "required", List.of("amount", "from_currency", "to_currency"))),
            Example04_McpTools::calculateCurrencyExchange);
        return server;
    }

    /** Serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response. */
    private static HttpServer serveMcp(McpServer server) throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> reply = server.handleRequest(body);
            if (reply == null) {
                exchange.sendResponseHeaders(204, -1);
            } else {
                byte[] payload = MAPPER.writeValueAsBytes(reply);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
            exchange.close();
        });
        http.start();
        return http;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 04: Model Context Protocol (MCP) ===");
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            McpServer server = buildServer(ish);
            HttpServer http = serveMcp(server);
            try (McpClient mcp = new McpClient(ish, McpTransportStartRequest.builder()
                    .url("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp").build())) {
                List<McpTransportAgentToolsResponseToolsItem> descriptors = mcp.agentTools();
                System.out.println("Remote MCP tools:");
                for (McpTransportAgentToolsResponseToolsItem item : descriptors) System.out.println("- " + item.name() + ": " + item.description());
                List<IshClient.Tool> tools = IshClient.Tool.fromDescriptors(MAPPER.valueToTree(descriptors));

                System.out.println("Direct MCP call: " + mcp.callTool(McpTransportCallToolRequest.builder()
                    .name("lookup_stock_price").arguments(Map.of("symbol", "AAPL")).build()));

                Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("stock_helper")
                    .instructions("Use the supplied market tools to answer the user.").build())
                    .modelProvider(scripted(
                        calls(call("call_1", "lookup_stock_price", Map.of("symbol", "GOOG"))),
                        reply("The MCP tool returned the GOOG quote.")))
                    .tools(tools));
                JsonNode result = agent.run("Look up GOOG.");
                System.out.println("Agent response: " + result.get("content").asText());
            } finally {
                http.stop(0);
            }
        }
    }
}
