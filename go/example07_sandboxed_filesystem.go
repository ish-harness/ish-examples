package main

import (
	"fmt"
	"os"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run07SandboxedFilesystem() error {
	fmt.Println("=== Example 07: Sandboxed Virtual Filesystem ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	tempDir, err := os.MkdirTemp("", "ish_go_sandbox_*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(tempDir)

	sandbox, err := ish.NewSandbox(client, tempDir)
	if err != nil {
		return err
	}
	defer sandbox.Close()

	if _, err := sandbox.WriteFile("appsettings.json", `{"env":"staging"}`); err != nil {
		return err
	}
	content, err := sandbox.ReadFile("appsettings.json", 1, 50)
	if err != nil {
		return err
	}
	fmt.Printf("Read appsettings.json:\n%s\n", content)

	if _, err := sandbox.ReadFile("../../etc/passwd", 1, 50); err != nil {
		fmt.Printf("Blocked traversal attempt: %v\n", err)
	} else {
		return fmt.Errorf("expected path traversal ../../etc/passwd to fail")
	}
	return nil
}
