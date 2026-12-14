package main

import (
	"context"
	"fmt"
	"os"
	"path/filepath"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run11CliCodingAgent() error {
	fmt.Println("=== Example 11: Sandboxed Workspace Editing ===")
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	workspace, err := os.MkdirTemp("", "ish_go_workspace_")
	if err != nil {
		return err
	}
	defer os.RemoveAll(workspace)
	if workspace, err = filepath.EvalSymlinks(workspace); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(workspace, "AGENTS.md"), []byte("# Coding Guidelines\nAlways verify bug fixes.\n"), 0o644); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(workspace, "math.py"), []byte("def add(a: int, b: int) -> int:\n    return a - b\n"), 0o644); err != nil {
		return err
	}

	sandbox, err := ish.NewLocalSandbox(&workspace, nil, nil, nil, nil, nil, nil, nil, nil)
	if err != nil {
		return err
	}
	defer sandbox.Close()

	fmt.Println("1. Workspace AGENTS.md:")
	out, err := sandbox.ReadFile("AGENTS.md", nil, nil)
	if err != nil {
		return err
	}
	fmt.Println(out)
	fmt.Println("2. Original math.py:")
	if out, err = sandbox.ReadFile("math.py", nil, nil); err != nil {
		return err
	}
	fmt.Println(out)

	fmt.Println("3. Agent fixing math.py with the sandbox tools")
	toolSet, err := ish.FilesystemTools(sandbox, nil)
	if err != nil {
		return err
	}
	fsTools, err := ish.ToolFromDescriptors(toolSet.Tools())
	if err != nil {
		return err
	}
	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("cli_coding_agent"),
		ModelProvider: scripted(
			callsReply(call("call_1", "read_file", map[string]any{"path": "AGENTS.md"})),
			callsReply(call("call_2", "edit_file", map[string]any{"path": "math.py", "target": "return a - b", "replacement": "return a + b"})),
			callsReply(call("call_3", "read_file", map[string]any{"path": "math.py"})),
			reply("Fixed add() in math.py and verified the change."),
		),
		Instructions: ptr("You are a coding agent. Follow the workspace guidelines and verify every fix."),
		Tools:        fsTools,
	})
	result, err := agent.Run(context.Background(), "Fix the bug in math.py.")
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)

	fmt.Println("4. Patched math.py:")
	if out, err = sandbox.ReadFile("math.py", nil, nil); err != nil {
		return err
	}
	fmt.Println(out)
	return nil
}
