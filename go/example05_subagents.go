package main

import (
	"context"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run05Subagents() error {
	fmt.Println("=== Example 05: Isolated Subagents ===")
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	// 1. Specialized tools for subagents
	searchMarketData := hostTool("search_market_data", "Fetch recent trends for a market sector.",
		map[string]any{"type": "object", "properties": map[string]any{"sector": map[string]any{"type": "string"}}, "required": []string{"sector"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Sector %v: Growth 14.2%% YoY, Top driver: Cloud AI infrastructure.", args["sector"]), nil
		})

	// 2. Worker subagent: its handler runs a separate agent with its own tools and model
	marketAnalyst := func(ctx context.Context, _ string, arguments any) (any, error) {
		worker := ish.AgentRunRequest{
			AgentName:    ptr("market_analyst"),
			SystemPrompt: ptr("You analyze market trends concisely in 2 sentences."),
			UserPrompt:   ptr(fmt.Sprint(object(arguments)["prompt"])),
		}
		workerHandlers := ish.AgentHandlers{
			Tools: []ish.HostTool{searchMarketData},
			Model: scripted(
				callsReply(call("call_1", "search_market_data", map[string]any{"sector": "Semiconductor"})),
				reply("Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
			),
		}
		result, err := client.AgentRun(ctx, worker, workerHandlers)
		if err != nil {
			return nil, err
		}
		return result.Content, nil
	}

	// 3. Lead agent has market_analyst as an isolated subagent primitive
	lead := ish.AgentRunRequest{
		AgentName:    ptr("lead_strategist"),
		SystemPrompt: ptr("You are a lead strategist. Delegate market research to your market_analyst subagent."),
		UserPrompt:   ptr("Give me an executive briefing on the Semiconductor market."),
	}
	leadHandlers := ish.AgentHandlers{
		HostSubagents: []ish.HostSubagent{{
			Descriptor: ish.HostSubagentDescriptor{Name: ptr("market_analyst"), Description: ptr("Analyzes market trends for a sector.")},
			Handler:    ish.BlockingToolHandler(marketAnalyst),
		}},
		Model: scripted(
			callsReply(call("call_1", "task", map[string]any{"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})),
			reply("Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
		),
	}

	fmt.Printf("User: %s\n", *lead.UserPrompt)
	res, err := client.AgentRun(context.Background(), lead, leadHandlers)
	if err != nil {
		return err
	}
	fmt.Printf("Lead Strategist Response: %s\n", res.Content)
	fmt.Printf("Parent conversation history turns: %d\n", len(res.History))
	fmt.Println("Notice: Subagent tool calls and internal deliberations were isolated to the child!")
	return nil
}
