package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

var stockPrices = map[string]float64{"AAPL": 224.50, "GOOG": 178.30, "MSFT": 418.20, "TSLA": 250.10}
var currencyRates = map[string]float64{"USD": 1.0, "EUR": 0.92, "GBP": 0.77, "JPY": 152.0}

func lookupStockPrice(args map[string]any) string {
	symbol := "UNKNOWN"
	if v, ok := args["symbol"]; ok {
		symbol = fmt.Sprint(v)
	}
	symbol = strings.ToUpper(symbol)
	price, ok := stockPrices[symbol]
	if !ok {
		price = 100.00
	}
	return fmt.Sprintf("Ticker %s: Price $%.2f USD (+1.45%% today)", symbol, price)
}

func calculateCurrencyExchange(args map[string]any) string {
	amount := number(args["amount"])
	source, target := "USD", "EUR"
	if v, ok := args["from_currency"]; ok {
		source = strings.ToUpper(fmt.Sprint(v))
	}
	if v, ok := args["to_currency"]; ok {
		target = strings.ToUpper(fmt.Sprint(v))
	}
	rate := func(code string) float64 {
		if r, ok := currencyRates[code]; ok {
			return r
		}
		return 1.0
	}
	return fmt.Sprintf("%.2f %s = %.2f %s", amount, source, amount/rate(source)*rate(target), target)
}

func buildMcpServer(client *ish.Client) (*ish.McpServer, error) {
	server := ish.NewMcpServer(client, "sample-mcp-server", "1.0.0")
	if err := server.AddTool(map[string]any{
		"name":        "lookup_stock_price",
		"description": "Fetch the latest stock price and ticker statistics.",
		"inputSchema": map[string]any{
			"type":       "object",
			"properties": map[string]any{"symbol": map[string]any{"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
			"required":   []string{"symbol"},
		},
	}, ish.HostFunc(func(_ context.Context, args map[string]any) (any, error) { return lookupStockPrice(args), nil })); err != nil {
		return nil, err
	}
	if err := server.AddTool(map[string]any{
		"name":        "calculate_currency_exchange",
		"description": "Convert an amount between two currencies.",
		"inputSchema": map[string]any{
			"type": "object",
			"properties": map[string]any{
				"amount":        map[string]any{"type": "number", "description": "Amount to convert"},
				"from_currency": map[string]any{"type": "string", "description": "Base currency code (e.g. USD)"},
				"to_currency":   map[string]any{"type": "string", "description": "Target currency code (e.g. EUR)"},
			},
			"required": []string{"amount", "from_currency", "to_currency"},
		},
	}, ish.HostFunc(func(_ context.Context, args map[string]any) (any, error) { return calculateCurrencyExchange(args), nil })); err != nil {
		return nil, err
	}
	return server, nil
}

// serveMcp serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response.
func serveMcp(server *ish.McpServer) (*http.Server, string, error) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, "", err
	}
	httpServer := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		reply, err := server.HandleRequest(r.Context(), string(body))
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		if reply == nil {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(reply)
	})}
	go func() { _ = httpServer.Serve(listener) }()
	return httpServer, "http://" + listener.Addr().String() + "/mcp", nil
}

func run04McpTools() error {
	fmt.Println("=== Example 04: Model Context Protocol (MCP) ===")
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()
	server, err := buildMcpServer(client)
	if err != nil {
		return err
	}
	httpServer, url, err := serveMcp(server)
	if err != nil {
		return err
	}
	defer httpServer.Close()

	mcp, err := ish.NewMcpClient(client, ish.McpTransportStartRequest{Url: &url})
	if err != nil {
		return err
	}
	defer mcp.Close()
	descriptors, err := mcp.AgentTools()
	if err != nil {
		return err
	}
	fmt.Println("Remote MCP tools:")
	for _, item := range descriptors {
		fmt.Printf("- %s: %s\n", item.Name, item.Description)
	}
	tools, err := ish.ToolFromDescriptors(descriptors)
	if err != nil {
		return err
	}

	direct, err := mcp.CallTool(ish.McpTransportCallToolRequest{Name: "lookup_stock_price", Arguments: map[string]any{"symbol": "AAPL"}})
	if err != nil {
		return err
	}
	fmt.Printf("Direct MCP call: %s\n", direct)

	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("stock_helper"),
		ModelProvider: scripted(
			callsReply(call("call_1", "lookup_stock_price", map[string]any{"symbol": "GOOG"})),
			reply("The MCP tool returned the GOOG quote."),
		),
		Instructions: ptr("Use the supplied market tools to answer the user."),
		Tools:        tools,
	})
	result, err := agent.Run(context.Background(), "Look up GOOG.")
	if err != nil {
		return err
	}
	fmt.Printf("Agent response: %s\n", result.Content)
	return nil
}
