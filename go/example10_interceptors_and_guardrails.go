package main

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// violation extracts the Rust policy message; each SDK words the wrapper differently, the policy message is the shared part.
func violation(err error) string {
	_, message, _ := strings.Cut(err.Error(), "Content Policy Violation:")
	return strings.TrimSpace(message)
}

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	searchKnowledge := tool("search_knowledge", "Find a short factual answer.",
		map[string]any{"type": "object", "properties": map[string]any{"topic": map[string]any{"type": "string"}}, "required": []string{"topic"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Knowledge on %v: quantum computing uses qubits.", args["topic"]), nil
		})
	readVault := tool("read_vault", "Read an entry from the vault.",
		map[string]any{"type": "object", "properties": map[string]any{"entry": map[string]any{"type": "string"}}, "required": []string{"entry"}},
		func(args map[string]any) (any, error) {
			return fmt.Sprintf("Vault entry %v: restricted launch codes.", args["entry"]), nil
		})

	metrics, err := ish.NewMetricsInterceptor(client)
	if err != nil {
		return err
	}
	defer metrics.Close()
	observer, err := metrics.Observer(ish.MetricsObserverRequest{})
	if err != nil {
		return err
	}

	var events []string
	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("secure_assistant"),
		ModelProvider: scripted(
			callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "quantum computing"})),
			reply("Quantum computing uses qubits."),
		),
		Instructions: ptr("Answer briefly using the supplied knowledge tool."),
		Tools:        []ish.Tool{searchKnowledge},
		Lifecycle: func(_ context.Context, request map[string]any) (any, bool, error) {
			name, ok := request["event"].(string)
			if !ok {
				name = "updated"
			}
			events = append(events, name)
			return nil, false, nil
		},
		LifecycleObservers: []ish.LifecycleObserver{observer},
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolInput:  []ish.AgentRunRequestGuardrailsToolInputItem{{BlockedKeywords: []string{"secret_key", "social security"}}},
			ToolOutput: []ish.AgentRunRequestGuardrailsToolOutputItem{{BlockedKeywords: []string{"restricted"}}},
		},
	})
	result, err := agent.Run(context.Background(), "Explain quantum computing.")
	if err != nil {
		return err
	}
	fmt.Println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
	fmt.Printf("   Assistant: %s\n", result.Content)
	fmt.Printf("   Lifecycle events: %s\n", strings.Join(events, ", "))
	snapshot, err := metrics.Metrics()
	if err != nil {
		return err
	}
	fmt.Printf("   Rust metrics: %s\n", canonical(map[string]any{"calls": snapshot.Calls, "errors": snapshot.Errors}))

	blockedInput := ish.NewAgent(client, ish.AgentRequest{
		AgentName:     ptr("guardrail_input_check"),
		ModelProvider: scripted(callsReply(call("call_1", "search_knowledge", map[string]any{"topic": "secret_key"}))),
		Tools:         []ish.Tool{searchKnowledge},
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolInput: []ish.AgentRunRequestGuardrailsToolInputItem{{BlockedKeywords: []string{"secret_key"}}},
		},
	})
	var guardrail *ish.GuardrailViolationError
	if _, err := blockedInput.Run(context.Background(), "Search for the supplied topic."); errors.As(err, &guardrail) {
		fmt.Printf("2. Rust guardrail rejected the tool input: %s\n", violation(err))
	} else {
		fmt.Println("2. NOT BLOCKED")
	}

	blockedOutput := ish.NewAgent(client, ish.AgentRequest{
		AgentName:     ptr("guardrail_output_check"),
		ModelProvider: scripted(callsReply(call("call_1", "read_vault", map[string]any{"entry": "alpha"}))),
		Tools:         []ish.Tool{readVault},
		Guardrails: &ish.AgentRunRequestGuardrails{
			ToolOutput: []ish.AgentRunRequestGuardrailsToolOutputItem{{BlockedKeywords: []string{"restricted"}}},
		},
	})
	if _, err := blockedOutput.Run(context.Background(), "Read the vault entry."); errors.As(err, &guardrail) {
		fmt.Printf("3. Rust guardrail rejected the tool output: %s\n", violation(err))
	} else {
		fmt.Println("3. NOT BLOCKED")
	}
	return nil
}
