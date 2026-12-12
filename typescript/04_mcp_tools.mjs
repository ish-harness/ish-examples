/**
 * Example 04: Model Context Protocol (MCP) Integration in TypeScript
 *
 * Demonstrates:
 * 1. Generating compliant JSON-RPC 2.0 MCP requests via Rust McpProtocol
 * 2. Simulating MCP server dispatch with capabilities and tools
 * 3. Extracting and parsing tool results through the native runtime
 */

import { IshClient, McpProtocol } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript MCP Tools Integration ===");

  const ish = new IshClient();
  try {
    const protocol = new McpProtocol(ish);

    // 1. Build an initialize request via native protocol
    const initReq = protocol.clientRequest(1, "initialize", {
      protocolVersion: "2024-11-05",
      capabilities: {},
      clientInfo: { name: "ish-ts-client", version: "1.0.0" },
    });
    console.log("1. Generated MCP initialize request:", JSON.stringify(initReq));

    // 2. Server dispatch for tools/list
    const toolsListReq = protocol.clientRequest(2, "tools/list", {});
    const serverTools = [
      {
        name: "calculate_tax",
        description: "Calculate sales tax for an amount and state rate.",
        inputSchema: {
          type: "object",
          properties: {
            amount: { type: "number" },
            rate: { type: "number" }
          },
          required: ["amount", "rate"]
        }
      }
    ];

    const dispatchRes = protocol.serverDispatch(toolsListReq, {
      serverName: "tax-mcp-service",
      serverVersion: "1.0.0",
      tools: serverTools,
    });
    console.log("\n2. Server dispatched tools/list response:");
    const discovered = protocol.tools(dispatchRes.response.result);
    console.log("Discovered Tools:", discovered);

    // 3. Complete tool execution response
    const toolCallRes = protocol.completeTool(3, "Tax calculated: $12.38 (8.25% on $150.00)");
    console.log("\n3. Formatted MCP Tool Result:", JSON.stringify(toolCallRes));
    const extractedText = protocol.toolText(toolCallRes.result);
    console.log("Extracted Tool Text:", extractedText);

    console.log("\nMCP Tools integration verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
