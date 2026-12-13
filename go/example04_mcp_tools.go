package main

import (
	"encoding/json"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run04McpTools() error {
	fmt.Println("=== Example 04: Model Context Protocol (MCP) ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	initReq, err := client.McpClientRequest(ish.McpClientRequestRequest{Id: 1, Method: new("initialize"), Params: map[string]any{"capabilities": map[string]any{}}})
	if err != nil {
		return err
	}
	initJSON, err := json.Marshal(initReq)
	if err != nil {
		return err
	}
	fmt.Printf("MCP Initialize Request: %s\n", initJSON)

	rpcResp, err := client.McpServerCompleteTool(ish.McpServerCompleteToolRequest{
		Id:            1,
		Text:          new("Tax calculated: $12.38 (8.25% on $150.00)"),
		IsError:       new(false),
		Modern:        new(true),
		ServerName:    new("ish-example-server"),
		ServerVersion: new("0.1.0"),
	})
	if err != nil {
		return err
	}
	fmt.Printf("MCP Tool Call JSON-RPC Response: %v\n", rpcResp.Extra)

	result, err := client.McpClientResult(ish.McpClientResultRequest{Response: rpcResp.Extra, ExpectedId: 1})
	if err != nil {
		return err
	}
	text, err := client.McpClientToolText(ish.McpClientToolTextRequest{Result: result})
	if err != nil {
		return err
	}
	if text.Text == nil {
		return fmt.Errorf("MCP tool result carried no text content")
	}
	fmt.Printf("Extracted Tool Result Text: %s\n", *text.Text)
	return nil
}
