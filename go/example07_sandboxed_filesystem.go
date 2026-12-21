// Example 07: sandboxed filesystem and declarative permissions. A Sandbox reads, writes, edits, lists, searches and
// deletes inside its root and refuses path traversal; it joins an agent directly; CodeEvaluator evaluates code and
// Permissions checks paths against declarative rules.
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run07SandboxedFilesystem() {
	fmt.Println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")
	directory := must(os.MkdirTemp("", "ish-sandbox-demo-"))
	defer os.RemoveAll(directory)
	directory = must(filepath.EvalSymlinks(directory))

	// 1. Create the sandbox; it joins the agent in step 8, where Rust adds its filesystem tools
	sandbox := must(ish.NewSandbox(ish.SandboxOptions{RootDir: &directory}))
	defer sandbox.Close()
	// The tool list is no longer public since 0.2.0 (agent_tools is internal): these are the tools Rust adds for a Sandbox.
	names := []string{"read_file", "write_file", "edit_file", "delete", "ls", "glob", "grep", "execute"}
	fmt.Printf("1. Loaded %d filesystem tools: %s\n", len(names), strings.Join(names, ", "))

	// 2. Write and Read a file
	fmt.Println("2. Writing 'config.json' inside sandbox:")
	fmt.Printf("   %s\n", must(sandbox.WriteFile("config.json", `{"app": "ish-harness", "port": 8080, "debug": true}`)))

	fmt.Println("3. Reading 'config.json':")
	fmt.Printf("   %s\n", must(sandbox.ReadFile("config.json")))

	// 4. Edit file using exact replacement
	fmt.Println("4. Editing 'config.json' (changing port to 9090):")
	fmt.Printf("   %s\n", must(sandbox.EditFileWith("config.json", `"port": 8080`, types.SandboxEditFileRequest{Replacement: `"port": 9090`})))

	// 5. List directory contents
	fmt.Println("5. Listing directory:")
	fmt.Printf("   %s\n", must(sandbox.ListWith(types.SandboxLsRequest{Path: new(".")})))

	// 6. Pattern search with glob and grep
	fmt.Println("6. Searching for files with glob and grep:")
	fmt.Printf("   glob(*.json) -> %s\n", must(sandbox.GlobWith(types.SandboxGlobRequest{Pattern: new("*.json")})))
	fmt.Printf("   grep(9090) -> %s\n", must(sandbox.Grep("9090")))

	// 7. Path traversal is refused by the sandbox
	fmt.Println("7. Path traversal attempt on '../../etc/passwd':")
	if _, err := sandbox.ReadFile("../../etc/passwd"); err != nil {
		fmt.Println("   Blocked: the sandbox refused a path outside its root.")
	} else {
		fmt.Println("   NOT BLOCKED")
	}

	// 8. An agent drives the same tools through a scripted host model
	fmt.Println("8. Agent using the filesystem tools:")
	agent := ish.Agent{
		Name:         new("file_assistant"),
		Instructions: new("You manage files inside the sandbox."),
		Sandbox:      sandbox,
		ModelHandler: scripted(
			callsReply(call("call_1", "write_file", map[string]any{"path": "notes.txt", "content": "Written by the agent."})),
			callsReply(call("call_2", "read_file", map[string]any{"path": "notes.txt"})),
			reply("I saved and re-read notes.txt."),
		),
	}
	result := must(agent.Run("Save a note and read it back."))
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	fmt.Printf("   notes.txt -> %s\n", must(sandbox.ReadFile("notes.txt")))

	// 9. In-process evaluation
	fmt.Println("9. In-process code evaluation with CodeEvaluator:")
	evaluated := must(ish.CodeEvaluator.Eval("sum([x**2 for x in range(1, 11)])"))
	fmt.Printf("   eval('sum([x**2 for x in range(1, 11)])') -> %s\n", evaluated)

	// 10. Declarative Permission Rules
	fmt.Println("10. Testing declarative permission enforcement:")
	permissions := must(ish.NewPermissions(ish.PermissionsOptions{Rules: []types.PermissionRule{
		{Paths: &[]string{".env*", "secrets/**"}, Operations: &[]string{"*"}, Mode: new("deny")},
		{Paths: &[]string{"*.json"}, Operations: &[]string{"read", "write"}, Mode: new("allow")},
	}}))
	defer permissions.Close()
	allowed := must(permissions.CheckWith("config.json", types.PermissionsCheckRequest{Operation: new("read")}))
	denied := must(permissions.CheckWith(".env.secret", types.PermissionsCheckRequest{Operation: new("read")}))
	fmt.Printf("   Check read on 'config.json': allowed=%t\n", allowed.Allowed)
	fmt.Printf("   Check read on '.env.secret': allowed=%t\n", denied.Allowed)

	// 11. Delete file
	fmt.Println("11. Deleting 'config.json' inside sandbox:")
	fmt.Printf("   %s\n", must(sandbox.Delete("config.json")))
}
