package main

import (
	"fmt"
	"os"
	"path/filepath"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run11CliCodingAgent() error {
	fmt.Println("=== Example 11: Sandboxed Workspace Editing ===")
	client, err := ish.NewIshClient(ish.ClientOptions{})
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

	sandbox, err := ish.Sandbox{}.Create(client, ish.SandboxCreateRequest{RootDir: &workspace})
	if err != nil {
		return err
	}
	defer sandbox.Close()

	fmt.Println("1. Workspace AGENTS.md:")
	guidelines, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("AGENTS.md")})
	if err != nil {
		return err
	}
	fmt.Println(val(guidelines.Output))
	fmt.Println("2. Original math.py:")
	original, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("math.py")})
	if err != nil {
		return err
	}
	fmt.Println(val(original.Output))

	fmt.Println("3. Agent fixing math.py with the sandbox tools")
	fsTools, err := sandbox.AgentTools(ish.SandboxToolsRequest{})
	if err != nil {
		return err
	}
	tools := fsTools.Tools
	request := ish.AgentRunRequest{
		AgentName:    ptr("cli_coding_agent"),
		SystemPrompt: ptr("You are a coding agent. Follow the workspace guidelines and verify every fix."),
		UserPrompt:   ptr("Fix the bug in math.py."),
		Tools:        tools,
	}
	handlers := ish.AgentHandlers{Model: scripted(
		callsReply(call("call_1", "read_file", map[string]any{"path": "AGENTS.md"})),
		callsReply(call("call_2", "edit_file", map[string]any{"path": "math.py", "target": "return a - b", "replacement": "return a + b"})),
		callsReply(call("call_3", "read_file", map[string]any{"path": "math.py"})),
		reply("Fixed add() in math.py and verified the change."),
	)}
	result, err := client.AgentRun(request, handlers, nil)
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", val(result.Content))
	fmt.Printf("   Tool calls: %d\n", val(result.ToolCallsCount))

	fmt.Println("4. Patched math.py:")
	patched, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("math.py")})
	if err != nil {
		return err
	}
	fmt.Println(val(patched.Output))
	return nil
}
