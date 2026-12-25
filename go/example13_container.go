package main

import (
	"fmt"
	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run13Container() {
	// Requires a local Docker or Podman engine.
	sandbox := must(ish.NewSandbox(ish.SandboxOptions{Container: &types.ContainerOptions{Image: "python:3.12-slim"}}))
	defer func() { check(sandbox.Close()) }()
	must(sandbox.WriteFile("note.txt", "Hello from the container."))
	fmt.Println(must(sandbox.ReadFile("note.txt")))
}
