package main

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run06Memory() error {
	client, err := ish.OpenIshClient(ish.ClientOptions{})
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

func demoScopedMemory(client ish.IshClient) error {
	fmt.Println("=== Example 06: Scoped Memory & AGENTS.md ===")
	fmt.Println("PART 1: Rust-backed Scoped In-Memory Store")

	// MemoryStore is process-local. Use a separate durable workflow or
	// application storage layer when memories must survive process restarts.
	store, err := ish.CreateMemoryStore(client, ish.MemoryCreateRequest{})
	if err != nil {
		return err
	}
	defer store.Close()

	// 1. Store memories across different scopes
	for _, memory := range [][3]string{
		{"user_name", "Dr. Eleanor Vance", "user"},
		{"preferred_format", "Bullet points with LaTeX math", "user"},
		{"db_host", "prod-cluster.internal:5432", "global"},
		{"session_context", "Debugging memory leak in worker pool", "thread"},
	} {
		if err := store.Store(ish.MemoryStoreRequest{Key: &memory[0], Content: &memory[1], Scope: &memory[2]}); err != nil {
			return err
		}
	}
	fmt.Println("1. Stored memories in the Rust-backed scoped store.")

	// 2. Retrieve memories by key
	fmt.Println("2. Direct memory recall by key:")
	for _, key := range []string{"user_name", "preferred_format"} {
		got, err := store.Get(ish.MemoryGetRequest{Key: ptr(key), Scope: ptr("user")})
		if err != nil {
			return err
		}
		fmt.Printf("   user:%s -> '%s'\n", key, *got.Value)
	}

	// 3. Substring search across all scopes
	fmt.Println("3. Substring search across all scopes:")
	found, err := store.Search(ish.MemorySearchRequest{Query: ptr("cluster")})
	if err != nil {
		return err
	}
	for _, r := range found.Results {
		fmt.Printf("   Found [%s] %s = %s\n", strings.ToUpper(r.Scope), r.Key, r.Content)
	}

	// 4. Integrate memory through the request fields; a scripted model uses the memory tools
	fmt.Println("4. Attaching Rust-generated memory instructions and tools explicitly:")
	memoryTools, err := store.AgentTools(ish.MemoryAgentToolsRequest{})
	if err != nil {
		return err
	}
	names := make([]string, 0, len(memoryTools.Tools))
	for _, item := range memoryTools.Tools {
		names = append(names, item.Name)
	}
	fmt.Printf("   Agent tools: %s\n", strings.Join(names, ", "))
	tools, err := convert[[]ish.ToolDescriptor](memoryTools.Tools)
	if err != nil {
		return err
	}
	promptBlock, err := store.GetSystemPromptBlock(ish.MemoryPromptRequest{})
	if err != nil {
		return err
	}
	parts := []string{"You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering."}
	if promptBlock.PromptBlock != "" {
		parts = append(parts, promptBlock.PromptBlock)
	}
	prompt := "What is my preferred output format?"
	request := ish.AgentRunRequest{
		AgentName:    ptr("memory_assistant"),
		SystemPrompt: ptr(strings.Join(parts, "\n\n")),
		UserPrompt:   &prompt,
		Tools:        tools,
	}
	handlers := ish.AgentHandlers{Model: scripted(
		callsReply(
			call("call_1", "recall_memory", map[string]any{"query": "preferred_format", "scope": "user"}),
			call("call_2", "persist_memory", map[string]any{"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
		),
		reply("Your preferred output format is bullet points with LaTeX math."),
	)}
	fmt.Printf("   User: %s\n", prompt)
	result, err := client.AgentRun(context.Background(), request, handlers)
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	persisted, err := store.Get(ish.MemoryGetRequest{Key: ptr("last_question"), Scope: ptr("thread")})
	if err != nil {
		return err
	}
	fmt.Printf("   Memory persisted by the agent: %s\n", *persisted.Value)
	return nil
}

func demoAgentsMd(client ish.IshClient, directory string) error {
	fmt.Println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")
	file := filepath.Join(directory, "AGENTS.md")

	// Write initial conventions
	if err := os.WriteFile(file, []byte("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n"), 0o644); err != nil {
		return err
	}
	repoMem, err := ish.CreateAgentsMdMemory(client, ish.AgentsMdCreateRequest{Path: &file})
	if err != nil {
		return err
	}
	defer repoMem.Close()
	fmt.Println("1. Initial Loaded AGENTS.md:")
	loaded, err := repoMem.Load(ish.AgentsMdLoadRequest{})
	if err != nil {
		return err
	}
	fmt.Println(loaded.Content)

	// Record newly learned pitfall
	fmt.Println("2. Recording new pitfall observed during execution...")
	if err := repoMem.AppendPitfall(ish.AgentsMdAppendPitfallRequest{
		Pitfall: ptr("Never mutate shared dictionary in place during concurrent coroutines."),
		Context: ptr("Worker pool race condition"),
	}); err != nil {
		return err
	}

	fmt.Println("3. Updated AGENTS.md with Pitfalls Section:")
	updated, err := repoMem.Load(ish.AgentsMdLoadRequest{})
	if err != nil {
		return err
	}
	fmt.Println(updated.Content)
	return nil
}
