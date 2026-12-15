package main

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// violation extracts the Rust policy message from a guardrail error.
// Each SDK words the wrapper differently; the Rust policy message is the shared part.
func violation(err error) string {
	_, message, _ := strings.Cut(err.Error(), "Content Policy Violation:")
	return strings.TrimSpace(message)
}

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
	client, err := ish.OpenIshClient(ish.ClientOptions{})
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

	metrics, err := ish.CreateMetricsInterceptor(client, ish.MetricsCreateRequest{})
	if err != nil {
		return err
	}
	defer metrics.Close()
	var mu sync.Mutex
	var events []string
	observe := ish.BlockingLifecycleHandler(func(_ context.Context, request ish.LifecycleRequest) (any, error) {
		mu.Lock()
		defer mu.Unlock()
		events = append(events, string(*request.Event))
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
		LifecycleObservers: []ish.LifecycleObserver{observer.Observer},
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolInput:  []ish.AgentRunRequestGuardrailsToolInputItem{{BlockedKeywords: []string{"secret_key", "social security"}}},
			ToolOutput: []ish.AgentRunRequestGuardrailsToolOutputItem{{BlockedKeywords: []string{"restricted"}}},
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
	result, err := client.AgentRun(context.Background(), request, handlers)
	if err != nil {
		return err
	}
	fmt.Println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Lifecycle events: %s\n", strings.Join(events, ", "))
	snapshot, err := metrics.Snapshot(ish.MetricsSnapshotRequest{})
	if err != nil {
		return err
	}
	fmt.Printf("   Rust metrics: %s\n", canonical(map[string]any{"calls": snapshot.Calls, "errors": snapshot.Errors}))

	blockedInput := ish.AgentRunRequest{
		AgentName:  ptr("guardrail_input_check"),
		UserPrompt: ptr("Search for the supplied topic."),
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolInput: []ish.AgentRunRequestGuardrailsToolInputItem{{BlockedKeywords: []string{"secret_key"}}},
		},
	}
	var violationError *ish.GuardrailViolationError
	_, err = client.AgentRun(context.Background(), blockedInput, ish.AgentHandlers{
		Tools: []ish.HostTool{searchKnowledge},
		Model: scripted(callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "secret_key"}))),
	})
	if errors.As(err, &violationError) {
		fmt.Printf("2. Rust guardrail rejected the tool input: %s\n", violation(err))
	} else if err != nil {
		return err
	} else {
		fmt.Println("2. NOT BLOCKED")
	}

	blockedOutput := ish.AgentRunRequest{
		AgentName:  ptr("guardrail_output_check"),
		UserPrompt: ptr("Read the vault entry."),
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolOutput: []ish.AgentRunRequestGuardrailsToolOutputItem{{BlockedKeywords: []string{"restricted"}}},
		},
	}
	_, err = client.AgentRun(context.Background(), blockedOutput, ish.AgentHandlers{
		Tools: []ish.HostTool{readVault},
		Model: scripted(callsReply(call("call_1", "read_vault", map[string]any{"entry": "alpha"}))),
	})
	if errors.As(err, &violationError) {
		fmt.Printf("3. Rust guardrail rejected the tool output: %s\n", violation(err))
	} else if err != nil {
		return err
	} else {
		fmt.Println("3. NOT BLOCKED")
	}
	return nil
}
