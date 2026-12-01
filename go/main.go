package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

func resolveSkillsDir() string {
	cwd, err := os.Getwd()
	if err != nil {
		return ""
	}
	dir := cwd
	for range 6 {
		for _, rel := range []string{
			filepath.Join("python", "skills"),
			filepath.Join("examples", "python", "skills"),
			filepath.Join("ish-examples", "python", "skills"),
		} {
			candidate := filepath.Join(dir, rel)
			if info, err := os.Stat(candidate); err == nil && info.IsDir() {
				return candidate
			}
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return ""
}

func runAll() error {
	steps := []struct {
		name string
		fn   func() error
	}{
		{"01_quickstart", run01Quickstart},
		{"02_workflows", run02Workflows},
		{"03_skills", run03Skills},
		{"04_mcp_tools", run04McpTools},
		{"05_subagents", run05Subagents},
		{"06_memory", run06Memory},
		{"07_sandboxed_filesystem", run07SandboxedFilesystem},
		{"08_approval_gates", run08ApprovalGates},
		{"09_streaming_and_server", run09StreamingAndServer},
		{"10_interceptors_and_guardrails", run10InterceptorsAndGuardrails},
		{"11_cli_coding_agent", run11CliCodingAgent},
	}
	for _, step := range steps {
		fmt.Printf("\n--- Running %s ---\n", step.name)
		if err := step.fn(); err != nil {
			return fmt.Errorf("%s failed: %w", step.name, err)
		}
	}
	return nil
}

func main() {
	topic := "all"
	if len(os.Args) > 1 {
		topic = strings.ToLower(os.Args[1])
	}

	fmt.Println("==================================================================")
	fmt.Printf("ISH Go SDK Examples Runner (Topic: %s)\n", topic)
	fmt.Println("==================================================================")

	var err error
	switch topic {
	case "01", "01_quickstart", "quickstart":
		err = run01Quickstart()
	case "02", "02_workflows", "workflows":
		err = run02Workflows()
	case "03", "03_skills", "skills":
		err = run03Skills()
	case "04", "04_mcp", "04_mcp_tools", "mcp":
		err = run04McpTools()
	case "05", "05_subagents", "subagents":
		err = run05Subagents()
	case "06", "06_memory", "memory":
		err = run06Memory()
	case "07", "07_sandbox", "07_sandboxed_filesystem", "sandbox":
		err = run07SandboxedFilesystem()
	case "08", "08_approval", "08_approval_gates", "approval":
		err = run08ApprovalGates()
	case "09", "09_streaming", "09_streaming_and_server", "streaming":
		err = run09StreamingAndServer()
	case "10", "10_interceptors", "10_interceptors_and_guardrails", "guardrails":
		err = run10InterceptorsAndGuardrails()
	case "11", "11_coding", "11_cli_coding_agent", "coding":
		err = run11CliCodingAgent()
	case "all":
		err = runAll()
	default:
		fmt.Fprintf(os.Stderr, "Unknown topic %q. Use 01..11 or all.\n", topic)
		os.Exit(1)
	}
	if err != nil {
		fmt.Fprintf(os.Stderr, "Example error: %v\n", err)
		os.Exit(1)
	}
}
