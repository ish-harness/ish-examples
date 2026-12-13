package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run01Quickstart() error {
	fmt.Println("=== Example 01: Quickstart & Context ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	store, err := ish.NewContextStore(client, ish.ContextCreateRequest{}, nil)
	if err != nil {
		return err
	}
	defer store.Close()

	if _, err := store.Set(ish.ContextSetRequest{Key: "mission_objective", Value: "Evaluate Go harness parity"}); err != nil {
		return err
	}
	if _, err := store.Set(ish.ContextSetRequest{Key: "status_flag", Value: "active"}); err != nil {
		return err
	}

	formatted, err := store.ListFormatted()
	if err != nil {
		return err
	}
	fmt.Printf("Context Entries:\n%s\n", formatted)

	tools, err := store.AgentTools(ish.ContextAgentToolsRequest{AgentName: new("analyst")})
	if err != nil {
		return err
	}
	fmt.Printf("Registered Context Agent Tools (%d):", len(tools))
	for _, t := range tools {
		fmt.Printf(" %v", t["name"])
	}
	fmt.Println()
	return nil
}
