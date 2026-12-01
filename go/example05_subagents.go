package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run05Subagents() error {
	fmt.Println("=== Example 05: Isolated Subagents & Fleet ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	sup := ish.NewSubagentSupport(client)
	sourceData := []ish.KeyValueEntry{
		{Key: "macro", Value: "positive"},
		{Key: "q3_margins", Value: "41.8% gross margin"},
	}

	prep, err := sup.PrepareTask(
		"Analyze Q3 hardware margins",
		sourceData,
		true,
		"Focus on quarter-over-quarter changes.",
	)
	if err != nil {
		return err
	}
	fmt.Printf("Prepared Scoped Prompt:\n%v\n", prep["prompt"])
	fmt.Printf("Context Keys Passed by Reference: %v\n", prep["context_keys"])
	return nil
}
