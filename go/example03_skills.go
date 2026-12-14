package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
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

func run03Skills() error {
	fmt.Println("=== Example 03: Progressive Skills ===")
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()
	registry, err := ish.NewSkillCatalog(client)
	if err != nil {
		return err
	}
	defer registry.Close()
	memory, err := ish.NewMemoryStore(client, ish.MemoryCreateRequest{}, nil)
	if err != nil {
		return err
	}
	defer memory.Close()

	// 1. Discover skills adhering to agentskills.io from disk
	skillsDir := resolveSkillsDir()
	if skillsDir == "" {
		return errors.New("python/skills directory not found")
	}
	if _, err := registry.AddSearchPath(ish.SkillsAddSearchPathRequest{Path: &skillsDir}); err != nil {
		return err
	}
	loaded, err := registry.List()
	if err != nil {
		return err
	}
	fmt.Printf("1. Discovered %d skills:\n", len(loaded))
	for _, entry := range loaded {
		fmt.Printf("   - %s: %s\n", entry[0], entry[1])
	}

	// 2. Level 1 Progressive Disclosure: Render system prompt catalog
	fmt.Println("2. Level 1 catalog prompt:")
	prompt, err := registry.GetCatalogPrompt(ish.SkillsPromptRequest{})
	if err != nil {
		return err
	}
	fmt.Println(prompt)

	// 3. Level 2 Progressive Disclosure: On-demand instruction inspection
	reviewDir := filepath.Join(skillsDir, "code-review")
	reviewContent, err := registry.Get(ish.SkillsGetRequest{Name: "code-review"})
	if err != nil {
		return err
	}
	fmt.Println("3. Level 2 instructions preview for code-review:")
	fmt.Println(preview(*reviewContent, 160))

	// 4. Level 3 Progressive Disclosure: References & Script Resources
	refs, err := registry.ListFiles(ish.SkillsListFilesRequest{SkillDir: &reviewDir, Subdir: ptr("references")})
	if err != nil {
		return err
	}
	fmt.Printf("4. Level 3 references for code-review: %s\n", jsonList(refs))
	checklist, err := registry.ReadReference(ish.SkillsReadReferenceRequest{SkillDir: &reviewDir, SkillName: ptr("code-review"), RelativePath: &refs[0]})
	if err != nil {
		return err
	}
	fmt.Printf("   %s preview:\n%s\n", refs[0], preview(checklist, 180))
	scripts, err := registry.ListFiles(ish.SkillsListFilesRequest{SkillDir: ptr(filepath.Join(skillsDir, "data-analyst")), Subdir: ptr("scripts")})
	if err != nil {
		return err
	}
	fmt.Printf("   Level 3 scripts for data-analyst: %s\n", jsonList(scripts))

	// 5. Compose the loaded skill with the shared Agent inputs
	runStaticAnalysis := tool("run_static_analysis", "Run AST analysis on source code.",
		map[string]any{"type": "object", "properties": map[string]any{"file_path": map[string]any{"type": "string"}}, "required": []string{"file_path"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Static analysis for %v: 0 warnings, syntax valid.", args["file_path"]), nil
		})
	secAnalyst, err := ish.NewHostSubagent("security_analyst", "Autonomous subagent for deep security analysis.",
		ish.HostSubagentFunc(func(_ context.Context, _ string, _ *string) (any, error) {
			return "Security audit pass: No injection or buffer vulnerabilities detected.", nil
		}), nil)
	if err != nil {
		return err
	}

	// MemoryStore remains a direct Rust-backed API. Attach its Rust-generated
	// prompt and tools explicitly through the common Agent fields.
	if err := memory.Store(ish.MemoryStoreRequest{Key: "review_policy", Content: "All pull requests must verify security invariants."}); err != nil {
		return err
	}
	activeReview, err := registry.Activate(ish.SkillsActivateRequest{Name: "code-review"})
	if err != nil {
		return err
	}
	memoryPrompt, err := memory.GetSystemPromptBlock()
	if err != nil {
		return err
	}
	var parts []string
	for _, part := range []string{activeReview.Content, memoryPrompt} {
		if part != "" {
			parts = append(parts, part)
		}
	}
	memoryDescriptors, err := memory.AgentTools()
	if err != nil {
		return err
	}
	memoryTools, err := ish.ToolFromDescriptors(memoryDescriptors)
	if err != nil {
		return err
	}

	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("lead_reviewer"),
		ModelProvider: scripted(
			callsReply(
				call("call_1", "run_static_analysis", map[string]any{"file_path": "src/main.py"}),
				call("call_2", "task", map[string]any{"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
			),
			reply("Review complete: static analysis is clean and the security audit found no issues."),
		),
		Tools:        append([]ish.Tool{runStaticAnalysis}, memoryTools...),
		Subagents:    []any{secAnalyst},
		Instructions: ptr(strings.Join(parts, "\n\n")),
	})

	fmt.Println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
	result, err := agent.Run(context.Background(), "Review src/main.py using the code-review skill.")
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	policy, err := memory.Get(ish.MemoryGetRequest{Key: "review_policy"})
	if err != nil {
		return err
	}
	fmt.Printf("   Memory lookup result: %s\n", *policy)
	return nil
}
