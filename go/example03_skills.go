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
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	// 1. Discover skills adhering to agentskills.io from disk
	skillsDir := resolveSkillsDir()
	if skillsDir == "" {
		return errors.New("python/skills directory not found")
	}
	registry, err := ish.CreateSkillCatalog(client, ish.SkillsCreateRequest{})
	if err != nil {
		return err
	}
	defer registry.Close()
	if _, err := registry.AddSearchPath(ish.SkillsAddSearchPathRequest{Path: &skillsDir}); err != nil {
		return err
	}
	listed, err := registry.List(ish.SkillsListRequest{})
	if err != nil {
		return err
	}
	fmt.Printf("1. Discovered %d skills:\n", len(listed.Skills))
	for _, entry := range listed.Skills {
		fmt.Printf("   - %s: %s\n", entry[0], entry[1])
	}

	// 2. Level 1 Progressive Disclosure: Render system prompt catalog
	fmt.Println("2. Level 1 catalog prompt:")
	catalog, err := registry.GetCatalogPrompt(ish.SkillsPromptRequest{})
	if err != nil {
		return err
	}
	fmt.Println(catalog.Prompt)

	// 3. Level 2 Progressive Disclosure: On-demand instruction inspection
	reviewDir := filepath.Join(skillsDir, "code-review")
	review, err := registry.Get(ish.SkillsGetRequest{Name: ptr("code-review")})
	if err != nil {
		return err
	}
	fmt.Println("3. Level 2 instructions preview for code-review:")
	fmt.Println(preview(*review.Content, 160))

	// 4. Level 3 Progressive Disclosure: References & Script Resources
	refs, err := registry.ListFiles(ish.SkillsListFilesRequest{SkillDir: &reviewDir, Subdir: ptr("references")})
	if err != nil {
		return err
	}
	fmt.Printf("4. Level 3 references for code-review: %s\n", jsonList(refs.Files))
	checklist, err := registry.ReadReference(ish.SkillsReadReferenceRequest{SkillDir: &reviewDir, SkillName: ptr("code-review"), RelativePath: &refs.Files[0]})
	if err != nil {
		return err
	}
	fmt.Printf("   %s preview:\n%s\n", refs.Files[0], preview(checklist.Content, 180))
	scripts, err := registry.ListFiles(ish.SkillsListFilesRequest{SkillDir: ptr(filepath.Join(skillsDir, "data-analyst")), Subdir: ptr("scripts")})
	if err != nil {
		return err
	}
	fmt.Printf("   Level 3 scripts for data-analyst: %s\n", jsonList(scripts.Files))

	// 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
	staticAnalysis := hostTool("run_static_analysis", "Run AST analysis on source code.",
		map[string]any{"type": "object", "properties": map[string]any{"file_path": map[string]any{"type": "string"}}, "required": []string{"file_path"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Static analysis for %v: 0 warnings, syntax valid.", args["file_path"]), nil
		})
	secAnalyst := ish.HostSubagent{
		Descriptor: ish.HostSubagentDescriptor{Name: ptr("security_analyst"), Description: ptr("Autonomous subagent for deep security analysis.")},
		Handler: ish.BlockingToolHandler(func(_ context.Context, _ string, _ any) (any, error) {
			return "Security audit pass: No injection or buffer vulnerabilities detected.", nil
		}),
	}

	// MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
	memory, err := ish.CreateMemoryStore(client, ish.MemoryCreateRequest{})
	if err != nil {
		return err
	}
	defer memory.Close()
	if err := memory.Store(ish.MemoryStoreRequest{Key: ptr("review_policy"), Content: ptr("All pull requests must verify security invariants.")}); err != nil {
		return err
	}
	activeReview, err := registry.Activate(ish.SkillsActivateRequest{Name: ptr("code-review")})
	if err != nil {
		return err
	}
	memoryPrompt, err := memory.GetSystemPromptBlock(ish.MemoryPromptRequest{})
	if err != nil {
		return err
	}
	var parts []string
	for _, part := range []string{activeReview.Content, memoryPrompt.PromptBlock} {
		if part != "" {
			parts = append(parts, part)
		}
	}
	memoryTools, err := memory.AgentTools(ish.MemoryAgentToolsRequest{})
	if err != nil {
		return err
	}
	tools, err := convert[[]ish.ToolDescriptor](memoryTools.Tools)
	if err != nil {
		return err
	}

	request := ish.AgentRunRequest{
		AgentName:    ptr("lead_reviewer"),
		SystemPrompt: ptr(strings.Join(parts, "\n\n")),
		UserPrompt:   ptr("Review src/main.py using the code-review skill."),
		Tools:        tools,
	}
	handlers := ish.AgentHandlers{
		Tools:         []ish.HostTool{staticAnalysis},
		HostSubagents: []ish.HostSubagent{secAnalyst},
		Model: scripted(
			callsReply(
				call("call_1", "run_static_analysis", map[string]any{"file_path": "src/main.py"}),
				call("call_2", "task", map[string]any{"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
			),
			reply("Review complete: static analysis is clean and the security audit found no issues."),
		),
	}

	fmt.Println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
	result, err := client.AgentRun(context.Background(), request, handlers)
	if err != nil {
		return err
	}
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Tool calls: %d\n", result.ToolCallsCount)
	recalled, err := memory.Get(ish.MemoryGetRequest{Key: ptr("review_policy")})
	if err != nil {
		return err
	}
	fmt.Printf("   Memory lookup result: %s\n", *recalled.Value)
	return nil
}
