// Example 10: guardrails, metrics and lifecycle callbacks. An agent runs with Rust guardrails, an OnLifecycle callback
// and the Metrics observer; two more runs show Rust rejecting a tool input and a tool output as GuardrailViolationError.
package main

import (
	"errors"
	"fmt"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	isherrors "github.com/ish-harness/ish-harness/sdks/go/ish/errors"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run10InterceptorsAndGuardrails() {
	fmt.Println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")

	searchKnowledge := ish.Tool{Name: "search_knowledge", Description: "Find a short factual answer.", Parameters: "topic: string",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			return fmt.Sprintf("Knowledge on %v: quantum computing uses qubits.", args["topic"]), nil
		}}
	readVault := ish.Tool{Name: "read_vault", Description: "Read an entry from the vault.", Parameters: "entry: string",
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			return fmt.Sprintf("Vault entry %v: restricted launch codes.", args["entry"]), nil
		}}

	metrics := must(ish.NewMetrics())
	defer metrics.Close()
	var mu sync.Mutex
	var events []string

	agent := ish.Agent{
		Name:               new("secure_assistant"),
		Instructions:       new("Answer briefly using the supplied knowledge tool."),
		Tools:              []ish.Tool{searchKnowledge},
		LifecycleObservers: []types.LifecycleObserver{must(metrics.Observer())},
		Guardrails: types.GuardrailSet{
			ToolInput:  []types.GuardrailRules{{BlockedKeywords: []string{"secret_key", "social security"}}},
			ToolOutput: []types.GuardrailRules{{BlockedKeywords: []string{"restricted"}}},
		},
		OnLifecycle: func(request types.LifecycleRequest) (any, error) {
			mu.Lock()
			defer mu.Unlock()
			events = append(events, string(request.Event))
			return nil, nil
		},
		ModelHandler: scripted(
			callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "quantum computing"})),
			reply("Quantum computing uses qubits."),
		),
	}
	result := must(agent.Run("Explain quantum computing."))
	fmt.Println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Lifecycle events: %s\n", strings.Join(events, ", "))
	snapshot := must(metrics.Snapshot())
	fmt.Printf("   Rust metrics: %s\n", canonical(map[string]any{"calls": snapshot.Calls, "errors": snapshot.Errors}))

	_, err := ish.Agent{
		Name:         new("guardrail_input_check"),
		Tools:        []ish.Tool{searchKnowledge},
		Guardrails:   types.GuardrailSet{ToolInput: []types.GuardrailRules{{BlockedKeywords: []string{"secret_key"}}}},
		ModelHandler: scripted(callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "secret_key"}))),
	}.Run("Search for the supplied topic.")
	if violation, ok := errors.AsType[*isherrors.GuardrailViolationError](err); ok {
		fmt.Printf("2. Rust guardrail rejected the tool input: %s\n", violation.Error())
	} else if err != nil {
		panic(err)
	} else {
		fmt.Println("2. NOT BLOCKED")
	}

	_, err = ish.Agent{
		Name:         new("guardrail_output_check"),
		Tools:        []ish.Tool{readVault},
		Guardrails:   types.GuardrailSet{ToolOutput: []types.GuardrailRules{{BlockedKeywords: []string{"restricted"}}}},
		ModelHandler: scripted(callsReply(call("call_1", "read_vault", map[string]any{"entry": "alpha"}))),
	}.Run("Read the vault entry.")
	if violation, ok := errors.AsType[*isherrors.GuardrailViolationError](err); ok {
		fmt.Printf("3. Rust guardrail rejected the tool output: %s\n", violation.Error())
	} else if err != nil {
		panic(err)
	} else {
		fmt.Println("3. NOT BLOCKED")
	}
}
