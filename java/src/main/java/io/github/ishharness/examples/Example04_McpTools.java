package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.McpClientRequestRequest;
import io.github.ishharness.McpClientToolTextRequest;
import io.github.ishharness.McpServerCompleteToolRequest;
import io.github.ishharness.Ops;
import java.nio.file.Path;
import java.util.Map;

public final class Example04_McpTools {
    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [04] ISH Java Model Context Protocol (MCP) Serialization ===");
            Ops ops = ish.ops();
            var req = ops.mcpClientRequest(McpClientRequestRequest.builder()
                    .id(1).method("initialize").params(Map.of("capabilities", Map.of()))
                    .protocolVersion("2026-07-28").clientName("ish-java").clientVersion("0.1.0").build());
            System.out.println("MCP Client Request: id=" + req.id() + ", method=" + req.method());

            var toolResult = ops.mcpServerCompleteTool(McpServerCompleteToolRequest.builder()
                    .id(1).text("Tax calculated: $12.38 (8.25% on $150.00)").build());
            String text = ops.mcpClientToolText(McpClientToolTextRequest.builder()
                    .result(toolResult.extra().get("result")).build()).text();
            System.out.println("MCP Tool Result Text: " + text);
        }
    }
}
