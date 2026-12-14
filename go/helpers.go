package main

import (
	"context"
	"encoding/json"
	"fmt"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// ptr returns a pointer to v (the generated request types use pointers for optional fields).
func ptr[T any](v T) *T { return &v }

// tool builds a host tool the agent's model can call.
func tool(name, description string, parameters map[string]any, fn func(args map[string]any) (any, error)) ish.Tool {
	return ish.Tool{
		Name:        name,
		Description: &description,
		Parameters:  parameters,
		Execute: ish.ToolFunc(func(_ context.Context, args map[string]any) (any, error) {
			return fn(args)
		}),
	}
}

// call builds one model tool call.
func call(id, name string, arguments map[string]any) ish.ToolCall {
	return ish.ToolCall{Id: id, Name: name, Arguments: arguments}
}

// scripted is a host model that answers from a fixed list of responses, one per model turn.
func scripted(responses ...ish.ModelResponse) *ish.HostModelProvider {
	var mu sync.Mutex
	next := 0
	return ish.NewHostModelProvider(ish.HostModelFunc(func(_ context.Context, _ ish.HostModelRequest) (ish.ModelResponse, error) {
		mu.Lock()
		defer mu.Unlock()
		if next >= len(responses) {
			return ish.ModelResponse{}, fmt.Errorf("scripted model has no response for turn %d", next+1)
		}
		response := responses[next]
		next++
		return response, nil
	}), nil)
}

// reply is a final model answer.
func reply(content string) ish.ModelResponse { return ish.ModelResponse{Content: &content} }

// callsReply is a model turn that calls tools.
func callsReply(calls ...ish.ToolCall) ish.ModelResponse { return ish.ModelResponse{ToolCalls: calls} }

// canonical prints a value as compact JSON with sorted keys, the same text every language prints.
func canonical(v any) string {
	raw, err := json.Marshal(v)
	if err != nil {
		return fmt.Sprintf("<%v>", err)
	}
	var generic any
	if err := json.Unmarshal(raw, &generic); err != nil {
		return string(raw)
	}
	out, _ := json.Marshal(generic) // map keys are sorted by encoding/json
	return string(out)
}
