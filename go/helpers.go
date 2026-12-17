package main

import (
	"encoding/json"
	"fmt"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// ptr returns a pointer to v (the generated request types use pointers for optional fields).
func ptr[T any](v T) *T { return &v }

// object reads a callback's JSON arguments as an object.
func object(arguments any) map[string]any {
	m, _ := arguments.(map[string]any)
	return m
}

// hostTool pairs a tool descriptor with a blocking handler.
func hostTool(name, description string, parameters map[string]any, fn func(args map[string]any) (any, error)) ish.HostTool {
	handler := ish.ToolHandler{}.Blocking(func(_ string, arguments any, _ *ish.Cancellation) (any, error) {
		return fn(object(arguments))
	})
	return ish.HostTool{
		Descriptor: &ish.ToolDescriptor{Name: &name, Description: &description, Parameters: parameters},
		Handler:    &handler,
	}
}

// call builds one model tool call.
func call(id, name string, arguments map[string]any) ish.ToolCall {
	return ish.ToolCall{Id: &id, Name: &name, Arguments: arguments}
}

// scripted is a host model that answers from a fixed list of responses, one per model turn.
func scripted(responses ...ish.ModelResponse) *ish.ModelHandler {
	var mu sync.Mutex
	next := 0
	handler := ish.ModelHandler{}.Blocking(func(_ ish.HostModelRequest, _ *ish.ModelChunks, _ *ish.Cancellation) (ish.ModelResponse, error) {
		mu.Lock()
		defer mu.Unlock()
		if next >= len(responses) {
			return ish.ModelResponse{}, fmt.Errorf("scripted model has no response for turn %d", next+1)
		}
		response := responses[next]
		next++
		return response, nil
	})
	return &handler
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

// number reads a JSON number argument: a callback receives int64 for a whole number and float64 for one with a fraction.
func number(v any) float64 {
	switch n := v.(type) {
	case int64:
		return float64(n)
	case float64:
		return n
	}
	return 0
}

// val reads an optional member: the value, or the zero value when Rust left it absent.
func val[T any](p *T) T {
	var zero T
	if p == nil {
		return zero
	}
	return *p
}
