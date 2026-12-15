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

type mcpTool struct {
	descriptor map[string]any
	run        func(args map[string]any) string
}

// buildMcpServer registers both tools and returns the server with the handler for each registered name.
func buildMcpServer(client ish.IshClient) (*ish.McpServer, map[string]ish.ToolHandler, error) {
	server, err := ish.CreateMcpServer(client, ish.McpServerCreateRequest{ServerName: ptr("sample-mcp-server"), ServerVersion: ptr("1.0.0")})
	if err != nil {
		return nil, nil, err
	}
	handlers := map[string]ish.ToolHandler{}
	tools := []mcpTool{
		{
			descriptor: map[string]any{
				"name":        "lookup_stock_price",
				"description": "Fetch the latest stock price and ticker statistics.",
				"inputSchema": map[string]any{
					"type":       "object",
					"properties": map[string]any{"symbol": map[string]any{"type": "string", "description": "Stock ticker symbol (e.g. AAPL, GOOG)"}},
					"required":   []string{"symbol"},
				},
			},
			run: lookupStockPrice,
		},
		{
			descriptor: map[string]any{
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
			},
			run: calculateCurrencyExchange,
		},
	}
	for _, tool := range tools {
		registered, err := server.Register(ish.McpServerRegisterRequest{Kind: ptr("tool"), Descriptor: tool.descriptor, HasHandler: ptr(true)})
		if err != nil {
			return nil, nil, err
		}
		run := tool.run
		handlers[registered.Handler] = ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			return run(object(arguments)), nil
		})
	}
	return server, handlers, nil
}

// serveMcp serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response.
func serveMcp(server *ish.McpServer, handlers map[string]ish.ToolHandler) (*http.Server, string, error) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, "", err
	}
	httpServer := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		var parsed any
		if err := json.Unmarshal(body, &parsed); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		handled, err := server.Handle(r.Context(), ish.McpServerHandleRequest{Request: parsed}, handlers)
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		if handled.Response == nil {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(*handled.Response)
	})}
	go func() { _ = httpServer.Serve(listener) }()
	return httpServer, "http://" + listener.Addr().String() + "/mcp", nil
}

func run04McpTools() error {
	fmt.Println("=== Example 04: Model Context Protocol (MCP) ===")
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()
	server, serverHandlers, err := buildMcpServer(client)
	if err != nil {
		return err
	}
	defer server.Close()
	httpServer, url, err := serveMcp(server, serverHandlers)
	if err != nil {
		return err
	}
	defer httpServer.Close()

	mcp, err := ish.CreateMcpClient(client, ish.McpTransportStartRequest{Url: &url})
	if err != nil {
		return err
	}
	defer mcp.Close()
	listed, err := mcp.AgentTools(ish.McpTransportAgentToolsRequest{})
	if err != nil {
		return err
	}
	fmt.Println("Remote MCP tools:")
	for _, item := range listed.Tools {
		fmt.Printf("- %s: %s\n", item.Name, item.Description)
	}

	direct, err := mcp.CallTool(ish.McpTransportCallToolRequest{Name: ptr("lookup_stock_price"), Arguments: map[string]any{"symbol": "AAPL"}})
	if err != nil {
		return err
	}
	fmt.Printf("Direct MCP call: %s\n", direct.Text)

	tools, err := convert[[]ish.ToolDescriptor](listed.Tools)
	if err != nil {
		return err
	}
	request := ish.AgentRunRequest{
		AgentName:    ptr("stock_helper"),
		SystemPrompt: ptr("Use the supplied market tools to answer the user."),
		UserPrompt:   ptr("Look up GOOG."),
		Tools:        tools,
	}
	handlers := ish.AgentHandlers{Model: scripted(
		callsReply(call("call_1", "lookup_stock_price", map[string]any{"symbol": "GOOG"})),
		reply("The MCP tool returned the GOOG quote."),
	)}
	result, err := client.AgentRun(context.Background(), request, handlers)
	if err != nil {
		return err
	}
	fmt.Printf("Agent response: %s\n", result.Content)
	return nil
}
