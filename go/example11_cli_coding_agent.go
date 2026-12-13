package main

import (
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

	workspace, err := os.MkdirTemp("", "ish_go_coding_*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(workspace)

	if err := os.WriteFile(filepath.Join(workspace, "AGENTS.md"), []byte("# Coding Guidelines\nAlways verify bug fixes.\n"), 0o644); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(workspace, "Math.go"), []byte("package math\n\nfunc Add(a, b int) int {\n\treturn a - b\n}\n"), 0o644); err != nil {
		return err
	}

	sandbox, err := ish.NewSandbox(client, ish.SandboxCreateRequest{RootDir: &workspace})
	if err != nil {
		return err
	}
	defer sandbox.Close()

	rules, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: "AGENTS.md", Offset: new(int64(1)), Limit: new(int64(20))})
	if err != nil {
		return err
	}
	fmt.Printf("Workspace AGENTS.md:\n%s\n", rules)

	if _, err := sandbox.EditFile(ish.SandboxEditFileRequest{Path: "Math.go", Target: "a - b", Replacement: new("a + b")}); err != nil {
		return err
	}
	patched, err := sandbox.ReadFile(ish.SandboxReadFileRequest{Path: "Math.go", Offset: new(int64(1)), Limit: new(int64(20))})
	if err != nil {
		return err
	}
	fmt.Printf("Patched Math.go:\n%s\n", patched)
	return nil
}
