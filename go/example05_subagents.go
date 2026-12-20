// Example 05: isolated subagents. A lead agent delegates to a Subagent whose plain function runs a separate worker agent
// with its own tool and model, so the worker's tool calls stay out of the lead's conversation.
package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run05Subagents() {
	fmt.Println("=== Example 05: Isolated Subagents ===")

	// 1. Specialized tools for subagents
	searchMarketData := ish.Tool{Name: "search_market_data", Description: "Fetch recent trends for a market sector.", Parameters: "sector: string",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			return fmt.Sprintf("Sector %v: Growth 14.2%% YoY, Top driver: Cloud AI infrastructure.", args["sector"]), nil
		}}

	// 2. Worker subagent: its function runs a separate agent with its own tools and model
	marketAnalyst := ish.Subagent{Name: "market_analyst", Description: "Analyzes market trends for a sector.",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			worker := ish.Agent{
				Name:         new("market_analyst"),
				Instructions: new("You analyze market trends concisely in 2 sentences."),
				Tools:        []ish.Tool{searchMarketData},
				ModelHandler: scripted(
					callsReply(call("call_1", "search_market_data", map[string]any{"sector": "Semiconductor"})),
					reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
				),
			}
			result, err := worker.Run(fmt.Sprint(args["prompt"]))
			if err != nil {
				return nil, err
			}
			return result.Content, nil
		}}

	// 3. Lead agent has market_analyst as an isolated subagent primitive
	lead := ish.Agent{
		Name:         new("lead_strategist"),
		Instructions: new("You are a lead strategist. Delegate market research to your market_analyst subagent."),
		Subagents:    []ish.Subagent{marketAnalyst},
		ModelHandler: scripted(
			callsReply(call("call_1", "task", map[string]any{"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})),
			reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
		),
	}

	prompt := "Give me an executive briefing on the Semiconductor market."
	fmt.Printf("User: %s\n", prompt)
	res := must(lead.Run(prompt))
	fmt.Printf("Lead Strategist Response: %s\n", res.Content)
	fmt.Printf("Parent conversation history turns: %d\n", len(res.History))
	fmt.Println("Notice: Subagent tool calls and internal deliberations were isolated to the child!")
}
