package main

import (
	"context"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run05Subagents() error {
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	// 1. Specialized tools for subagents
	searchMarketData := tool("search_market_data", "Fetch recent trends for a market sector.",
		map[string]any{"type": "object", "properties": map[string]any{"sector": map[string]any{"type": "string"}}, "required": []string{"sector"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Sector %v: Growth 14.2%% YoY, Top driver: Cloud AI infrastructure.", args["sector"]), nil
		})

	// 2. Worker Subagents
	marketAnalyst := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("market_analyst"),
		ModelProvider: scripted(
			callsReply(call("call_1", "search_market_data", map[string]any{"sector": "Semiconductor"})),
			reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
		),
		Instructions: ptr("You analyze market trends concisely in 2 sentences."),
		Tools:        []ish.Tool{searchMarketData},
	})
	analystSubagent, err := ish.NewSubagent(nil, marketAnalyst, map[string]any{
		"name": "market_analyst", "description": "Analyzes market trends for a sector.",
	})
	if err != nil {
		return err
	}

	fmt.Println("=== Example 05: Isolated Subagents ===")
	// Lead agent has market_analyst as an isolated subagent primitive
	lead := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("lead_strategist"),
		ModelProvider: scripted(
			callsReply(call("call_1", "task", map[string]any{"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})),
			reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
		),
		Instructions: ptr("You are a lead strategist. Delegate market research to your market_analyst subagent."),
		Subagents:    []any{analystSubagent},
	})

	prompt := "Give me an executive briefing on the Semiconductor market."
	fmt.Printf("User: %s\n", prompt)
	res, err := lead.RunAsync(context.Background(), prompt).Wait()
	if err != nil {
		return err
	}
	fmt.Printf("Lead Strategist Response: %s\n", res.Content)
	fmt.Printf("Parent conversation history turns: %d\n", len(res.History))
	fmt.Println("Notice: Subagent tool calls and internal deliberations were isolated to the child!")
	return nil
}
