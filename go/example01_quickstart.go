package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run01Quickstart() error {
	fmt.Println("=== Example 01: Quickstart & Context ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	store, err := ish.NewContextStore(client, "")
	if err != nil {
		return err
	}
	defer store.Close()

	if _, err := store.Set("mission_objective", "Evaluate Go harness parity"); err != nil {
		return err
	}
	if _, err := store.Set("status_flag", "active"); err != nil {
		return err
	}

	formatted, err := store.ListFormatted()
	if err != nil {
		return err
	}
	fmt.Printf("Context Entries:\n%s\n", formatted)

	tools, err := store.AgentTools("analyst", "")
	if err != nil {
		return err
	}
	fmt.Printf("Registered Context Agent Tools (%d):", len(tools))
	for _, t := range tools {
		fmt.Printf(" %s", t.Name)
	}
	fmt.Println()
	return nil
}
