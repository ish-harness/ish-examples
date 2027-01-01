// Example 04: Model Context Protocol. An McpServer serves plain-function tools over HTTP, an McpClient lists and calls
// them, and an agent uses them through its McpClients member.
package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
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

// mcpTools are the server's tools: plain functions with the parameter short form.
func mcpTools() []ish.Tool {
	return []ish.Tool{
		{Name: "lookup_stock_price", Description: "Fetch the latest stock price and ticker statistics.", Parameters: "symbol: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) { return lookupStockPrice(args), nil }},
		{Name: "calculate_currency_exchange", Description: "Convert an amount between two currencies.",
			Parameters: "amount: number, from_currency: string, to_currency: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
				return calculateCurrencyExchange(args), nil
			}},
	}
}

// serveMcp serves the MCP server over HTTP on a free local port; Rust validates every request and builds every response.
func serveMcp(server *ish.McpServer, tools []ish.Tool) (*http.Server, string) {
	listener := must(net.Listen("tcp", "127.0.0.1:0"))
	httpServer := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		var parsed any
		if err := json.Unmarshal(body, &parsed); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		response, err := server.Handle(parsed, tools)
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		if response == nil {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(response)
	})}
	go func() { _ = httpServer.Serve(listener) }()
	return httpServer, "http://" + listener.Addr().String() + "/mcp"
}

func run04McpTools() {
	fmt.Println("=== Example 04: Model Context Protocol (MCP) ===")
	server := must(ish.NewMcpServer(ish.McpServerOptions{ServerName: "sample-mcp-server", ServerVersion: "1.0.0"}))
	defer server.Close()
	httpServer, url := serveMcp(server, mcpTools())
	defer httpServer.Close()

	mcp := must(ish.NewMcpClient(ish.McpClientOptions{URL: &url}))
	defer mcp.Close()
	fmt.Println("Remote MCP tools:")
	for _, item := range must(mcp.Tools()) {
		tool := object(item)
		fmt.Printf("- %s: %s\n", tool["name"], tool["description"])
	}

	direct := must(mcp.CallToolWith("lookup_stock_price", types.McpTransportCallToolRequest{Arguments: map[string]any{"symbol": "AAPL"}}))
	fmt.Printf("Direct MCP call: %s\n", direct.Text)

	agent := ish.Agent{
		Name:         new("stock_helper"),
		Instructions: new("Use the supplied market tools to answer the user."),
		McpClients:   []*ish.McpClient{mcp},
		ModelHandler: scripted(
			callsReply(call("call_1", "lookup_stock_price", map[string]any{"symbol": "GOOG"})),
			reply("The MCP tool returned the GOOG quote."),
		),
	}
	result := must(agent.Run("Look up GOOG."))
	fmt.Printf("Agent response: %s\n", result.Content)
}
