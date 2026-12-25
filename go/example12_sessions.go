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
	fmt.Println("Session:", must(session.ID()))
}
