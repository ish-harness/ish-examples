package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run06Memory() error {
	fmt.Println("=== Example 06: Scoped Memory & AGENTS.md ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	mem, err := ish.NewMemoryStore(client, "")
	if err != nil {
		return err
	}
	defer mem.Close()

	if err := mem.Store("db_host", "10.0.4.21:5432 cluster primary", "global"); err != nil {
		return err
	}
	if err := mem.Store("preferred_lang", "go", "user"); err != nil {
		return err
	}

	val, err := mem.Get("db_host", "global")
	if err != nil {
		return err
	}
	if val != nil {
		fmt.Printf("Retrieved global db_host: %s\n", *val)
	}

	searchRes, err := mem.Search("cluster", "")
	if err != nil {
		return err
	}
	fmt.Printf("Search hits for 'cluster': %d\n", len(searchRes.Entries))
	for _, entry := range searchRes.Entries {
		fmt.Printf(" - [%s] %s: %s\n", entry.Scope, entry.Key, entry.Content)
	}
	return nil
}
