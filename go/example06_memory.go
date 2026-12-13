package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run06Memory() error {
	fmt.Println("=== Example 06: Scoped Memory & AGENTS.md ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	mem, err := ish.NewMemoryStore(client, ish.MemoryCreateRequest{}, nil)
	if err != nil {
		return err
	}
	defer mem.Close()

	if err := mem.Store(ish.MemoryStoreRequest{Key: "db_host", Content: "10.0.4.21:5432 cluster primary", Scope: new("global")}); err != nil {
		return err
	}
	if err := mem.Store(ish.MemoryStoreRequest{Key: "preferred_lang", Content: "go", Scope: new("user")}); err != nil {
		return err
	}

	val, err := mem.Get(ish.MemoryGetRequest{Key: "db_host", Scope: new("global")})
	if err != nil {
		return err
	}
	if val != nil {
		fmt.Printf("Retrieved global db_host: %s\n", *val)
	}

	searchRes, err := mem.Search(ish.MemorySearchRequest{Query: "cluster"})
	if err != nil {
		return err
	}
	fmt.Printf("Search hits for 'cluster': %d\n", len(searchRes.Results))
	for _, entry := range searchRes.Results {
		fmt.Printf(" - [%s] %s: %s\n", entry.Scope, entry.Key, entry.Content)
	}
	return nil
}
