package main

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func demoScopedMemory(client *ish.Client) error {
	fmt.Println("=== Example 06: Scoped Memory & AGENTS.md ===")
	fmt.Println("PART 1: Rust-backed Scoped In-Memory Store")

	// MemoryStore is process-local. Use a separate durable workflow or
	// application storage layer when memories must survive process restarts.
	store, err := ish.NewMemoryStore(client, ish.MemoryCreateRequest{}, nil)
	if err != nil {
		return err
	}
	defer store.Close()

	// 1. Store memories across different scopes
	for _, m := range []ish.MemoryStoreRequest{
		{Key: "user_name", Content: "Dr. Eleanor Vance", Scope: ptr("user")},
		{Key: "preferred_format", Content: "Bullet points with LaTeX math", Scope: ptr("user")},
		{Key: "db_host", Content: "prod-cluster.internal:5432", Scope: ptr("global")},
		{Key: "session_context", Content: "Debugging memory leak in worker pool", Scope: ptr("thread")},
	} {
		if err := store.Store(m); err != nil {
			return err
		}
	}
	fmt.Println("1. Stored memories in the Rust-backed scoped store.")

	// 2. Retrieve memories by key
	fmt.Println("2. Direct memory recall by key:")
	for _, key := range []string{"user_name", "preferred_format"} {
		value, err := store.Get(ish.MemoryGetRequest{Key: key, Scope: ptr("user")})
		if err != nil {
			return err
		}
		fmt.Printf("   user:%s -> '%s'\n", key, *value)
	}

	// 3. Substring search across all scopes
	fmt.Println("3. Substring search across all scopes:")
	found, err := store.Search(ish.MemorySearchRequest{Query: "cluster"})
	if err != nil {
		return err
	}
	for _, entry := range found.Results {
		fmt.Printf("   Found [%s] %s = %s\n", strings.ToUpper(entry.Scope), entry.Key, entry.Content)
	}

	// 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
	fmt.Println("4. Attaching Rust-generated memory instructions and tools explicitly:")
	descriptors, err := store.AgentTools()
	if err != nil {
		return err
	}
	tools, err := ish.ToolFromDescriptors(descriptors)
	if err != nil {
		return err
	}
	names := make([]string, len(tools))
	for i, item := range tools {
		names[i] = item.Name
	}
	fmt.Printf("   Agent tools: %s\n", strings.Join(names, ", "))
	memoryPrompt, err := store.GetSystemPromptBlock()
	if err != nil {
		return err
	}
	instructions := "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering."
	if memoryPrompt != "" {
		instructions += "\n\n" + memoryPrompt
	}
	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("memory_assistant"),
		ModelProvider: scripted(
			callsReply(
				call("call_1", "recall_memory", map[string]any{"query": "preferred_format", "scope": "user"}),
				call("call_2", "persist_memory", map[string]any{"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
			),
			reply("Your preferred output format is bullet points with LaTeX math."),
		),
		Instructions: &instructions,
		Tools:        tools,
	})
	prompt := "What is my preferred output format?"
	fmt.Printf("   User: %s\n", prompt)
	result, err := agent.Run(context.Background(), prompt)
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	persisted, err := store.Get(ish.MemoryGetRequest{Key: "last_question", Scope: ptr("thread")})
	if err != nil {
		return err
	}
	fmt.Printf("   Memory persisted by the agent: %s\n", *persisted)
	return nil
}

func demoAgentsMd(client *ish.Client, directory string) error {
	fmt.Println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")

	file := filepath.Join(directory, "AGENTS.md")
	// Write initial conventions
	if err := os.WriteFile(file, []byte("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n"), 0o644); err != nil {
		return err
	}

	repoMem, err := ish.NewAgentsMdMemory(client, ish.AgentsMdCreateRequest{Path: &file})
	if err != nil {
		return err
	}
	defer repoMem.Close()
	fmt.Println("1. Initial Loaded AGENTS.md:")
	content, err := repoMem.Load()
	if err != nil {
		return err
	}
	fmt.Println(content)

	// Record newly learned pitfall
	fmt.Println("2. Recording new pitfall observed during execution...")
	if err := repoMem.AppendPitfall(ish.AgentsMdAppendPitfallRequest{
		Pitfall: ptr("Never mutate shared dictionary in place during concurrent coroutines."),
		Context: ptr("Worker pool race condition"),
	}); err != nil {
		return err
	}

	fmt.Println("3. Updated AGENTS.md with Pitfalls Section:")
	content, err = repoMem.Load()
	if err != nil {
		return err
	}
	fmt.Println(content)
	return nil
}

func run06Memory() error {
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()
	if err := demoScopedMemory(client); err != nil {
		return err
	}
	directory, err := os.MkdirTemp("", "ish-memory-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	return demoAgentsMd(client, directory)
}
