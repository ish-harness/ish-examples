package main

import (
	"errors"
	"fmt"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
	client, err := ish.NewIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	searchKnowledge := hostTool("search_knowledge", "Find a short factual answer.",
		map[string]any{"type": "object", "properties": map[string]any{"topic": map[string]any{"type": "string"}}, "required": []string{"topic"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Knowledge on %v: quantum computing uses qubits.", args["topic"]), nil
		})
	readVault := hostTool("read_vault", "Read an entry from the vault.",
		map[string]any{"type": "object", "properties": map[string]any{"entry": map[string]any{"type": "string"}}, "required": []string{"entry"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Vault entry %v: restricted launch codes.", args["entry"]), nil
		})

	metrics, err := ish.MetricsInterceptor{}.Create(client, ish.MetricsCreateRequest{})
	if err != nil {
		return err
	}
	defer metrics.Close()
	var mu sync.Mutex
	var events []string
	observe := ish.LifecycleHandler{}.Blocking(func(request ish.LifecycleRequest, _ *ish.Cancellation) (any, error) {
		mu.Lock()
		defer mu.Unlock()
		events = append(events, string(val(request.Event)))
		return nil, nil
	})

	observer, err := metrics.Observer(ish.MetricsObserverRequest{})
	if err != nil {
		return err
	}
	request := ish.AgentRunRequest{
		AgentName:          ptr("secure_assistant"),
		SystemPrompt:       ptr("Answer briefly using the supplied knowledge tool."),
		UserPrompt:         ptr("Explain quantum computing."),
		LifecycleObservers: []ish.LifecycleObserver{*observer.Observer},
		Guardrails: &ish.GuardrailSet{
			ToolInput:  []ish.GuardrailRules{{BlockedKeywords: []string{"secret_key", "social security"}}},
			ToolOutput: []ish.GuardrailRules{{BlockedKeywords: []string{"restricted"}}},
		},
	}
	handlers := ish.AgentHandlers{
		Tools:     []ish.HostTool{searchKnowledge},
		Lifecycle: &observe,
		Model: scripted(
			callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "quantum computing"})),
			reply("Quantum computing uses qubits."),
		),
	}
	result, err := client.AgentRun(request, handlers, nil)
	if err != nil {
		return err
	}
	fmt.Println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
	fmt.Printf("   Assistant: %s\n", val(result.Content))
	fmt.Printf("   Lifecycle events: %s\n", strings.Join(events, ", "))
	snapshot, err := metrics.Snapshot(ish.MetricsSnapshotRequest{})
	if err != nil {
		return err
	}
	fmt.Printf("   Rust metrics: %s\n", canonical(map[string]any{"calls": snapshot.Calls, "errors": snapshot.Errors}))

	blockedInput := ish.AgentRunRequest{
		AgentName:  ptr("guardrail_input_check"),
		UserPrompt: ptr("Search for the supplied topic."),
		Guardrails: &ish.GuardrailSet{
			ToolInput: []ish.GuardrailRules{{BlockedKeywords: []string{"secret_key"}}},
		},
	}
	var violationError *ish.GuardrailViolationError
	_, err = client.AgentRun(blockedInput, ish.AgentHandlers{
		Tools: []ish.HostTool{searchKnowledge},
		Model: scripted(callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "secret_key"}))),
	}, nil)
	if errors.As(err, &violationError) {
		fmt.Printf("2. Rust guardrail rejected the tool input: %s\n", violationError.Error())
	} else if err != nil {
		return err
	} else {
		fmt.Println("2. NOT BLOCKED")
	}

	blockedOutput := ish.AgentRunRequest{
		AgentName:  ptr("guardrail_output_check"),
		UserPrompt: ptr("Read the vault entry."),
		Guardrails: &ish.GuardrailSet{
			ToolOutput: []ish.GuardrailRules{{BlockedKeywords: []string{"restricted"}}},
		},
	}
	_, err = client.AgentRun(blockedOutput, ish.AgentHandlers{
		Tools: []ish.HostTool{readVault},
		Model: scripted(callsReply(call("call_1", "read_vault", map[string]any{"entry": "alpha"}))),
	}, nil)
	if errors.As(err, &violationError) {
		fmt.Printf("3. Rust guardrail rejected the tool output: %s\n", violationError.Error())
	} else if err != nil {
		return err
	} else {
		fmt.Println("3. NOT BLOCKED")
	}
	return nil
}
