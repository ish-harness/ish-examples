package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run05Subagents() error {
	fmt.Println("=== Example 05: Isolated Subagents & Fleet ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	req := ish.SubagentTaskPrepareRequest{
		Prompt:               "Analyze Q3 hardware margins",
		PassByReference:      new(true),
		SubagentInstructions: new("Focus on quarter-over-quarter changes."),
		SourceData: []ish.SubagentTaskPrepareRequestSourceDataItem{
			{Key: "macro", Value: "positive"},
			{Key: "q3_margins", Value: "41.8% gross margin"},
		},
	}

	prep, err := client.SubagentTaskPrepare(req)
	if err != nil {
		return err
	}
	fmt.Printf("Prepared Scoped Prompt:\n%v\n", prep.Prompt)
	fmt.Printf("Context Keys Passed by Reference: %v\n", prep.ContextKeys)
	return nil
}
