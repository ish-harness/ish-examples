// Example 06: scoped memory and AGENTS.md. A Memory stores and recalls entries by scope and joins an agent directly, so
// Rust adds its prompt block and memory tools; an AgentsMd file records a pitfall learned during execution.
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run06Memory() {
	demoScopedMemory()
	directory := must(os.MkdirTemp("", "ish-memory-demo-"))
	defer os.RemoveAll(directory)
	demoAgentsMd(directory)
}

func demoScopedMemory() {
	fmt.Println("=== Example 06: Scoped Memory & AGENTS.md ===")
	fmt.Println("PART 1: Rust-backed Scoped In-Memory Store")

	// Memory is process-local. Use a separate durable workflow or
	// application storage layer when memories must survive process restarts.
	store := must(ish.NewMemory(ish.MemoryOptions{}))
	defer store.Close()

	// 1. Store memories across different scopes
	for _, memory := range [][3]string{
		{"user_name", "Dr. Eleanor Vance", "user"},
		{"preferred_format", "Bullet points with LaTeX math", "user"},
		{"db_host", "prod-cluster.internal:5432", "global"},
		{"session_context", "Debugging memory leak in worker pool", "thread"},
	} {
		check(store.StoreWith(memory[0], memory[1], types.MemoryStoreRequest{Scope: &memory[2]}))
	}
	fmt.Println("1. Stored memories in the Rust-backed scoped store.")

	// 2. Retrieve memories by key
	fmt.Println("2. Direct memory recall by key:")
	for _, key := range []string{"user_name", "preferred_format"} {
		fmt.Printf("   user:%s -> '%s'\n", key, *must(store.GetWith(key, types.MemoryGetRequest{Scope: new("user")})))
	}

	// 3. Substring search across all scopes
	fmt.Println("3. Substring search across all scopes:")
	for _, r := range must(store.Search("cluster")).Results {
		fmt.Printf("   Found [%s] %s = %s\n", strings.ToUpper(r.Scope), r.Key, r.Content)
	}

	// 4. The Memory joins the agent: Rust adds its prompt block and its two tools; a scripted model uses the tools
	fmt.Println("4. Attaching Rust-generated memory instructions and tools explicitly:")
	// The tool list is no longer public since 0.2.0 (agent_tools is internal): these are the names Rust adds for a Memory.
	fmt.Printf("   Agent tools: %s\n", strings.Join([]string{"recall_memory", "persist_memory"}, ", "))
	agent := ish.Agent{
		Name:         new("memory_assistant"),
		Instructions: new("You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering."),
		Memory:       store,
		ModelHandler: scripted(
			callsReply(
				call("call_1", "recall_memory", map[string]any{"query": "preferred_format", "scope": "user"}),
				call("call_2", "persist_memory", map[string]any{"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
			),
			reply("Your preferred output format is bullet points with LaTeX math."),
		),
	}
	prompt := "What is my preferred output format?"
	fmt.Printf("   User: %s\n", prompt)
	result := must(agent.Run(prompt))
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	fmt.Printf("   Memory persisted by the agent: %s\n", *must(store.GetWith("last_question", types.MemoryGetRequest{Scope: new("thread")})))
}

func demoAgentsMd(directory string) {
	fmt.Println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")
	file := filepath.Join(directory, "AGENTS.md")

	// Write initial conventions
	check(os.WriteFile(file, []byte("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n"), 0o644))
	repoMem := must(ish.NewAgentsMd(ish.AgentsMdOptions{Path: file}))
	defer repoMem.Close()
	fmt.Println("1. Initial Loaded AGENTS.md:")
	fmt.Println(must(repoMem.Load()))

	// Record newly learned pitfall
	fmt.Println("2. Recording new pitfall observed during execution...")
	check(repoMem.AppendPitfallWith("Never mutate shared dictionary in place during concurrent coroutines.",
		types.AgentsMdAppendPitfallRequest{Context: "Worker pool race condition"}))

	fmt.Println("3. Updated AGENTS.md with Pitfalls Section:")
	fmt.Println(must(repoMem.Load()))
}
