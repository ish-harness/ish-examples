// Example 03: progressive skills. Skills discovers agentskills.io skills on disk and discloses them level by level, and
// an agent composes the activated skill with a plain-function tool, a subagent and a Memory.
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"path/filepath"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

// preview returns the first n characters of text.
func preview(text string, n int) string {
	runes := []rune(text)
	if len(runes) > n {
		return string(runes[:n])
	}
	return text
}

func jsonList(items []string) string {
	raw, _ := json.Marshal(items)
	return string(raw)
}

func run03Skills() {
	fmt.Println("=== Example 03: Progressive Skills ===")

	// 1. Discover skills adhering to agentskills.io from disk
	skillsDir := resolveSkillsDir()
	if skillsDir == "" {
		panic(errors.New("python/skills directory not found"))
	}
	registry := must(ish.NewSkills())
	defer registry.Close()
	must(registry.AddSearchPath(skillsDir))
	listed := must(registry.List())
	fmt.Printf("1. Discovered %d skills:\n", len(listed.Skills))
	for _, entry := range listed.Skills {
		fmt.Printf("   - %s: %s\n", entry[0], entry[1])
	}

	// 2. Level 1 Progressive Disclosure: Render system prompt catalog
	fmt.Println("2. Level 1 catalog prompt:")
	fmt.Println(must(registry.PromptText()))

	// 3. Level 2 Progressive Disclosure: On-demand instruction inspection
	reviewDir := filepath.Join(skillsDir, "code-review")
	review := must(registry.Get("code-review"))
	fmt.Println("3. Level 2 instructions preview for code-review:")
	fmt.Println(preview(*review.Content, 160))

	// 4. Level 3 Progressive Disclosure: References & Script Resources
	refs := must(registry.FilesWith(reviewDir, types.SkillsListFilesRequest{Subdir: new("references")}))
	fmt.Printf("4. Level 3 references for code-review: %s\n", jsonList(refs))
	checklist := must(registry.ReadReference(reviewDir, "code-review", refs[0]))
	fmt.Printf("   %s preview:\n%s\n", refs[0], preview(checklist, 180))
	scripts := must(registry.FilesWith(filepath.Join(skillsDir, "data-analyst"), types.SkillsListFilesRequest{Subdir: new("scripts")}))
	fmt.Printf("   Level 3 scripts for data-analyst: %s\n", jsonList(scripts))

	// 5. Compose the loaded skill with a tool, a subagent and a Memory: Rust adds the memory's prompt block and tools
	staticAnalysis := ish.Tool{Name: "run_static_analysis", Description: "Run AST analysis on source code.", Parameters: "file_path: string",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			return fmt.Sprintf("Static analysis for %v: 0 warnings, syntax valid.", args["file_path"]), nil
		}}
	secAnalyst := ish.Subagent{Name: "security_analyst", Description: "Autonomous subagent for deep security analysis.",
		Function: func(map[string]any, *ish.Cancellation) (any, error) {
			return "Security audit pass: No injection or buffer vulnerabilities detected.", nil
		}}

	memory := must(ish.NewMemory(ish.MemoryOptions{}))
	defer memory.Close()
	check(memory.Store("review_policy", "All pull requests must verify security invariants."))
	activeReview := must(registry.Activate("code-review"))

	agent := ish.Agent{
		Name:         new("lead_reviewer"),
		Instructions: &activeReview.Content,
		Tools:        []ish.Tool{staticAnalysis},
		Subagents:    []ish.Subagent{secAnalyst},
		Memory:       memory,
		ModelHandler: scripted(
			callsReply(
				call("call_1", "run_static_analysis", map[string]any{"file_path": "src/main.py"}),
				call("call_2", "task", map[string]any{"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
			),
			reply("Review complete: static analysis is clean and the security audit found no issues."),
		),
	}

	fmt.Println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
	result := must(agent.Run("Review src/main.py using the code-review skill."))
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	fmt.Printf("   Memory lookup result: %s\n", *must(memory.Get("review_policy")))
}
