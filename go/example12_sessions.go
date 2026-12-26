package main

import (
	"fmt"
	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run12Sessions() {
	mode := types.SessionModeReadonly
	session := must((ish.Agent{}).StartSessionWith(types.AgentSessionOptions{Mode: &mode}))
	defer func() { check(session.Close()) }()
	opened := "no"
	if must(session.ID()) != "" { // the id names the stored session; it differs on every run
		opened = "yes"
	}
	fmt.Println("Session opened:", opened)
}
