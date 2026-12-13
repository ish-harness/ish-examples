package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run03Skills() error {
	fmt.Println("=== Example 03: Progressive Skills ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	catalog, err := ish.NewSkillCatalog(client)
	if err != nil {
		return err
	}
	defer catalog.Close()

	skillsDir := resolveSkillsDir()
	if skillsDir != "" {
		res, err := catalog.AddSearchPath(ish.SkillsAddSearchPathRequest{Path: &skillsDir})
		if err != nil {
			return err
		}
		fmt.Printf("Loaded skills from %s: %v\n", skillsDir, res.Loaded)
	} else {
		if err := catalog.Register(ish.SkillsRegisterRequest{Name: new("code-review"), Description: new("Review code diffs for correctness"), Content: new("# Code Review\nCheck invariants and tests.")}); err != nil {
			return err
		}
		fmt.Println("Registered inline fallback skill: code-review")
	}

	entries, err := catalog.List()
	if err != nil {
		return err
	}
	fmt.Printf("Total Skills Registered: %d\n", len(entries))

	prompt, err := catalog.GetCatalogPrompt(ish.SkillsPromptRequest{MaxItems: new(int64(5))})
	if err != nil {
		return err
	}
	preview := prompt
	if len(preview) > 220 {
		preview = preview[:220] + "..."
	}
	fmt.Printf("Catalog Prompt Preview:\n%s\n", preview)
	return nil
}
