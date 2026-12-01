package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ishharness.IshClient;
import io.github.ishharness.McpProtocol;
import java.nio.file.Path;

public final class Example04_McpTools {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [04] ISH Java Model Context Protocol (MCP) Serialization ===");
            McpProtocol mcp = new McpProtocol(ish);
            JsonNode idNode = MAPPER.readTree("1");
            JsonNode paramsNode = MAPPER.readTree("{\"capabilities\":{}}");
            JsonNode req = mcp.clientRequest(idNode, "initialize", paramsNode, "2026-07-28", "ish-java", "0.1.0");
            System.out.println("MCP Client Request: id=" + req.get("id") + ", method=" + req.get("method"));

            JsonNode toolResult = mcp.completeTool(idNode, "Tax calculated: $12.38 (8.25% on $150.00)", false, false);
            String text = mcp.toolText(toolResult.get("result"));
            System.out.println("MCP Tool Result Text: " + text);
        }
    }
}
