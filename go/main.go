// Runs one example by topic (01..14) or all of them; every example uses the ish 0.2.3 surface with no client.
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

func runAll() {
	steps := []struct {
		name string
		fn   func()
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
		{"12_sessions", run12Sessions},
		{"13_container", run13Container},
		{"14_postgres_sessions", run14PostgresSessions},
	}
	for _, step := range steps {
		fmt.Printf("\n--- Running %s ---\n", step.name)
		step.fn()
	}
}

func main() {
	topic := "all"
	if len(os.Args) > 1 {
		topic = strings.ToLower(os.Args[1])
	}

	// An example stops with must; report its error the way every language does.
	defer func() {
		if r := recover(); r != nil {
			fmt.Fprintf(os.Stderr, "Example error: %v\n", r)
			os.Exit(1)
		}
	}()
	switch topic {
	case "01", "01_quickstart", "quickstart":
		run01Quickstart()
	case "02", "02_workflows", "workflows":
		run02Workflows()
	case "03", "03_skills", "skills":
		run03Skills()
	case "04", "04_mcp", "04_mcp_tools", "mcp":
		run04McpTools()
	case "05", "05_subagents", "subagents":
		run05Subagents()
	case "06", "06_memory", "memory":
		run06Memory()
	case "07", "07_sandbox", "07_sandboxed_filesystem", "sandbox":
		run07SandboxedFilesystem()
	case "08", "08_approval", "08_approval_gates", "approval":
		run08ApprovalGates()
	case "09", "09_streaming", "09_streaming_and_server", "streaming":
		run09StreamingAndServer()
	case "10", "10_interceptors", "10_interceptors_and_guardrails", "guardrails":
		run10InterceptorsAndGuardrails()
	case "11", "11_coding", "11_cli_coding_agent", "coding":
		run11CliCodingAgent()
	case "12", "12_sessions":
		run12Sessions()
	case "13", "13_container":
		run13Container()
	case "14", "14_postgres_sessions":
		run14PostgresSessions()
	case "all":
		runAll()
	default:
		fmt.Fprintf(os.Stderr, "Unknown topic %q. Use 01..14 or all.\n", topic)
		os.Exit(1)
	}
}
