// Example 11: sandboxed workspace editing. A coding agent with a Sandbox member reads the workspace AGENTS.md, fixes a
// bug in math.py with the sandbox tools Rust adds, and verifies the change.
package main

import (
	"fmt"
	"os"
	"path/filepath"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run11CliCodingAgent() {
	fmt.Println("=== Example 11: Sandboxed Workspace Editing ===")

	workspace := must(os.MkdirTemp("", "ish_go_workspace_"))
	defer os.RemoveAll(workspace)
	workspace = must(filepath.EvalSymlinks(workspace))
	check(os.WriteFile(filepath.Join(workspace, "AGENTS.md"), []byte("# Coding Guidelines\nAlways verify bug fixes.\n"), 0o644))
	check(os.WriteFile(filepath.Join(workspace, "math.py"), []byte("def add(a: int, b: int) -> int:\n    return a - b\n"), 0o644))

	sandbox := must(ish.NewSandbox(ish.SandboxOptions{RootDir: &workspace}))
	defer sandbox.Close()

	fmt.Println("1. Workspace AGENTS.md:")
	fmt.Println(must(sandbox.ReadFile("AGENTS.md")))
	fmt.Println("2. Original math.py:")
	fmt.Println(must(sandbox.ReadFile("math.py")))

	fmt.Println("3. Agent fixing math.py with the sandbox tools")
	agent := ish.Agent{
		Name:         new("cli_coding_agent"),
		Instructions: new("You are a coding agent. Follow the workspace guidelines and verify every fix."),
		Sandbox:      sandbox,
		ModelHandler: scripted(
			callsReply(call("call_1", "read_file", map[string]any{"path": "AGENTS.md"})),
			callsReply(call("call_2", "edit_file", map[string]any{"path": "math.py", "target": "return a - b", "replacement": "return a + b"})),
			callsReply(call("call_3", "read_file", map[string]any{"path": "math.py"})),
			reply("Fixed add() in math.py and verified the change."),
		),
	}
	result := must(agent.Run("Fix the bug in math.py."))
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)

	fmt.Println("4. Patched math.py:")
	fmt.Println(must(sandbox.ReadFile("math.py")))
}
