package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run07SandboxedFilesystem() error {
	fmt.Println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")
	directory, err := os.MkdirTemp("", "ish-sandbox-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	if directory, err = filepath.EvalSymlinks(directory); err != nil {
		return err
	}
	client, err := ish.NewIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	// 1. Create the sandbox and retrieve its tools
	sandbox, err := ish.Sandbox{}.Create(client, ish.SandboxCreateRequest{RootDir: &directory})
	if err != nil {
		return err
	}
	defer sandbox.Close()
	fsTools, err := sandbox.AgentTools(ish.SandboxToolsRequest{})
	if err != nil {
		return err
	}
	names := make([]string, 0, len(fsTools.Tools))
	for _, item := range fsTools.Tools {
		names = append(names, val(item.Name))
	}
	fmt.Printf("1. Loaded %d filesystem tools: %s\n", len(fsTools.Tools), strings.Join(names, ", "))

	// 2. Write and Read a file
	fmt.Println("2. Writing 'config.json' inside sandbox:")
	written, err := sandbox.WriteFile(ish.SandboxWriteFileRequest{Path: ptr("config.json"), Content: ptr(`{"app": "ish-harness", "port": 8080, "debug": true}`)})
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", val(written.Output))

	fmt.Println("3. Reading 'config.json':")
	read, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("config.json")})
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", val(read.Output))

	// 4. Edit file using exact replacement
	fmt.Println("4. Editing 'config.json' (changing port to 9090):")
	edited, err := sandbox.EditFile(ish.SandboxEditFileRequest{Path: ptr("config.json"), Target: ptr(`"port": 8080`), Replacement: ptr(`"port": 9090`)})
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", val(edited.Output))

	// 5. List directory contents
	fmt.Println("5. Listing directory:")
	listed, err := sandbox.List(ish.SandboxLsRequest{Path: ptr(".")})
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", val(listed.Output))

	// 6. Pattern search with glob and grep
	fmt.Println("6. Searching for files with glob and grep:")
	globbed, err := sandbox.Glob(ish.SandboxGlobRequest{Pattern: ptr("*.json")})
	if err != nil {
		return err
	}
	fmt.Printf("   glob(*.json) -> %s\n", val(globbed.Output))
	grepped, err := sandbox.Grep(ish.SandboxGrepRequest{Query: ptr("9090")})
	if err != nil {
		return err
	}
	fmt.Printf("   grep(9090) -> %s\n", val(grepped.Output))

	// 7. Path traversal is refused by the sandbox
	fmt.Println("7. Path traversal attempt on '../../etc/passwd':")
	if _, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("../../etc/passwd")}); err != nil {
		fmt.Println("   Blocked: the sandbox refused a path outside its root.")
	} else {
		fmt.Println("   NOT BLOCKED")
	}

	// 8. An agent drives the same tools through a scripted host model
	fmt.Println("8. Agent using the filesystem tools:")
	tools := fsTools.Tools
	request := ish.AgentRunRequest{
		AgentName:    ptr("file_assistant"),
		SystemPrompt: ptr("You manage files inside the sandbox."),
		UserPrompt:   ptr("Save a note and read it back."),
		Tools:        tools,
	}
	handlers := ish.AgentHandlers{Model: scripted(
		callsReply(call("call_1", "write_file", map[string]any{"path": "notes.txt", "content": "Written by the agent."})),
		callsReply(call("call_2", "read_file", map[string]any{"path": "notes.txt"})),
		reply("I saved and re-read notes.txt."),
	)}
	result, err := client.AgentRun(request, handlers, nil)
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", val(result.Content))
	fmt.Printf("   Tool calls: %d\n", val(result.ToolCallsCount))
	notes, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: ptr("notes.txt")})
	if err != nil {
		return err
	}
	fmt.Printf("   notes.txt -> %s\n", val(notes.Output))

	// 9. In-process evaluation
	fmt.Println("9. In-process code evaluation with CodeEvaluator:")
	evaluator := ish.NewCodeEvaluator(client)
	evaluated, err := evaluator.EvalCode(ish.SandboxEvalExpressionRequest{Code: ptr("sum([x**2 for x in range(1, 11)])")})
	if err != nil {
		return err
	}
	if err := evaluator.Close(); err != nil {
		return err
	}
	fmt.Printf("   eval('sum([x**2 for x in range(1, 11)])') -> %s\n", val(evaluated.Output))

	// 10. Declarative Permission Rules
	fmt.Println("10. Testing declarative permission enforcement:")
	permissions, err := ish.PermissionsManager{}.Create(client, ish.PermissionsCreateRequest{Rules: []ish.PermissionRule{
		{Paths: []string{".env*", "secrets/**"}, Operations: []string{"*"}, Mode: ptr("deny")},
		{Paths: []string{"*.json"}, Operations: []string{"read", "write"}, Mode: ptr("allow")},
	}})
	if err != nil {
		return err
	}
	defer permissions.Close()
	allowed, err := permissions.Explain(ish.PermissionsCheckRequest{Operation: ptr("read"), Path: ptr("config.json")})
	if err != nil {
		return err
	}
	denied, err := permissions.Explain(ish.PermissionsCheckRequest{Operation: ptr("read"), Path: ptr(".env.secret")})
	if err != nil {
		return err
	}
	fmt.Printf("   Check read on 'config.json': allowed=%t\n", val(allowed.Allowed))
	fmt.Printf("   Check read on '.env.secret': allowed=%t\n", val(denied.Allowed))

	// 11. Delete file
	fmt.Println("11. Deleting 'config.json' inside sandbox:")
	deleted, err := sandbox.Delete(ish.SandboxDeleteRequest{Path: ptr("config.json")})
	if err != nil {
		return err
	}
	fmt.Printf("   %s\n", val(deleted.Output))
	return nil
}
