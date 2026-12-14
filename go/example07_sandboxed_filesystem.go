package main

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run07SandboxedFilesystem() error {
	fmt.Println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	directory, err := os.MkdirTemp("", "ish-sandbox-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	if directory, err = filepath.EvalSymlinks(directory); err != nil {
		return err
	}

	sandbox, err := ish.NewLocalSandbox(&directory, nil, nil, nil, nil, nil, nil, nil, nil)
	if err != nil {
		return err
	}
	defer sandbox.Close()

	// 1. Instantiate the sandbox and retrieve its 8 tools
	toolSet, err := ish.FilesystemTools(sandbox, nil)
	if err != nil {
		return err
	}
	fsTools, err := ish.ToolFromDescriptors(toolSet.Tools())
	if err != nil {
		return err
	}
	names := make([]string, len(fsTools))
	for i, item := range fsTools {
		names[i] = item.Name
	}
	fmt.Printf("1. Loaded %d filesystem tools: %s\n", len(fsTools), strings.Join(names, ", "))

	// 2. Write and Read a file
	fmt.Println("2. Writing 'config.json' inside sandbox:")
	out, err := sandbox.WriteFile("config.json", ptr(`{"app": "ish-harness", "port": 8080, "debug": true}`))
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", out)

	fmt.Println("3. Reading 'config.json':")
	if out, err = sandbox.ReadFile("config.json", nil, nil); err != nil {
		return err
	}
	fmt.Printf("   %s\n", out)

	// 4. Edit file using exact replacement
	fmt.Println("4. Editing 'config.json' (changing port to 9090):")
	if out, err = sandbox.EditFile("config.json", `"port": 8080`, ptr(`"port": 9090`)); err != nil {
		return err
	}
	fmt.Printf("   %s\n", out)

	// 5. List directory contents
	fmt.Println("5. Listing directory:")
	if out, err = sandbox.Ls(ptr(".")); err != nil {
		return err
	}
	fmt.Printf("   %s\n", out)

	// 6. Pattern search with glob and grep
	fmt.Println("6. Searching for files with glob and grep:")
	if out, err = sandbox.Glob(ptr("*.json"), nil); err != nil {
		return err
	}
	fmt.Printf("   glob(*.json) -> %s\n", out)
	if out, err = sandbox.Grep("9090", nil, nil); err != nil {
		return err
	}
	fmt.Printf("   grep(9090) -> %s\n", out)

	// 7. Path traversal is refused by the sandbox
	fmt.Println("7. Path traversal attempt on '../../etc/passwd':")
	if _, err := sandbox.ReadFile("../../etc/passwd", nil, nil); err != nil {
		fmt.Println("   Blocked: the sandbox refused a path outside its root.")
	} else {
		fmt.Println("   NOT BLOCKED")
	}

	// 8. An agent drives the same tools through a scripted host model
	fmt.Println("8. Agent using the filesystem tools:")
	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("file_assistant"),
		ModelProvider: scripted(
			callsReply(call("call_1", "write_file", map[string]any{"path": "notes.txt", "content": "Written by the agent."})),
			callsReply(call("call_2", "read_file", map[string]any{"path": "notes.txt"})),
			reply("I saved and re-read notes.txt."),
		),
		Instructions: ptr("You manage files inside the sandbox."),
		Tools:        fsTools,
	})
	result, err := agent.Run(context.Background(), "Save a note and read it back.")
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	if out, err = sandbox.ReadFile("notes.txt", nil, nil); err != nil {
		return err
	}
	fmt.Printf("   notes.txt -> %s\n", out)

	// 9. In-process Python evaluation
	fmt.Println("9. In-process code evaluation with CodeEvaluator:")
	expression := "sum([x**2 for x in range(1, 11)])"
	evaluated, err := ish.NewCodeEvaluator(client).EvalCode(ish.SandboxEvalExpressionRequest{Code: expression})
	if err != nil {
		return err
	}
	fmt.Printf("   eval_code('%s') -> %s\n", expression, evaluated)

	// 10. Declarative Permission Rules
	fmt.Println("10. Testing declarative permission enforcement:")
	permissions, err := ish.NewPermissionsManager(client, ish.PermissionsCreateRequest{Rules: []ish.PermissionRule{
		{Paths: []string{".env*", "secrets/**"}, Operations: []string{"*"}, Mode: ptr("deny")},
		{Paths: []string{"*.json"}, Operations: []string{"read", "write"}, Mode: ptr("allow")},
	}})
	if err != nil {
		return err
	}
	defer permissions.Close()
	for _, check := range []string{"config.json", ".env.secret"} {
		allowed, err := permissions.Check(ish.PermissionsCheckRequest{Operation: ptr("read"), Path: ptr(check)})
		if err != nil {
			return err
		}
		fmt.Printf("   Check read on '%s': allowed=%t\n", check, allowed)
	}

	// 11. Delete file
	fmt.Println("11. Deleting 'config.json' inside sandbox:")
	if out, err = sandbox.Delete("config.json", nil); err != nil {
		return err
	}
	fmt.Printf("   %s\n", out)
	return nil
}
