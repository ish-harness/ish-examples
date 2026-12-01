package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run04McpTools() error {
	fmt.Println("=== Example 04: Model Context Protocol (MCP) ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	mcp := ish.NewMcpProtocol(client)
	initReq, err := mcp.ClientRequest(1, "initialize", map[string]any{"capabilities": map[string]any{}}, "", "", "")
	if err != nil {
		return err
	}
	fmt.Printf("MCP Initialize Request: %v\n", initReq)

	rpcResp, err := mcp.CompleteToolValue(
		1,
		"Tax calculated: $12.38 (8.25% on $150.00)",
		nil,
		false,
		true,
		"ish-example-server",
		"0.1.0",
	)
	if err != nil {
		return err
	}
	fmt.Printf("MCP Tool Call JSON-RPC Response: %v\n", rpcResp)

	result, err := mcp.ClientResult(rpcResp, 1)
	if err != nil {
		return err
	}
	text, err := mcp.ToolText(result)
	if err != nil {
		return err
	}
	fmt.Printf("Extracted Tool Result Text: %s\n", text)
	return nil
}
