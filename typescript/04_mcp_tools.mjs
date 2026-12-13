/**
 * Example 04: Model Context Protocol (MCP) Integration in TypeScript
 *
 * Demonstrates:
 * 1. Generating compliant JSON-RPC 2.0 MCP requests via the Rust MCP operations
 * 2. Simulating MCP server dispatch with capabilities and tools
 * 3. Extracting and parsing tool results through the native runtime
 */

import { IshClient } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript MCP Tools Integration ===");

  const ish = new IshClient();
  try {
    // 1. Build an initialize request via native protocol
    const initReq = ish.mcpClientRequest({
      id: 1,
      method: "initialize",
      params: { capabilities: {} },
      protocol_version: "2024-11-05",
      client_name: "ish-ts-client",
      client_version: "1.0.0",
    });
    console.log("1. Generated MCP initialize request:", JSON.stringify(initReq));

    // 2. Server dispatch for tools/list
    const toolsListReq = ish.mcpClientRequest({ id: 2, method: "tools/list", params: {} });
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

    const dispatchRes = ish.mcpServerDispatch({
      request: toolsListReq,
      server_name: "tax-mcp-service",
      server_version: "1.0.0",
      tools: serverTools,
    });
    console.log("\n2. Server dispatched tools/list response:");
    const discovered = ish.mcpClientTools({ result: dispatchRes.response.result }).tools;
    console.log("Discovered Tools:", discovered);

    // 3. Complete tool execution response
    const toolCallRes = ish.mcpServerCompleteTool({ id: 3, text: "Tax calculated: $12.38 (8.25% on $150.00)" });
    console.log("\n3. Formatted MCP Tool Result:", JSON.stringify(toolCallRes));
    const extractedText = ish.mcpClientToolText({ result: toolCallRes.result }).text;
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
