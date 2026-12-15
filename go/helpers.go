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

// object reads a callback's JSON arguments as an object.
func object(arguments any) map[string]any {
	m, _ := arguments.(map[string]any)
	return m
}

// hostTool pairs a tool descriptor with a blocking handler.
func hostTool(name, description string, parameters map[string]any, fn func(args map[string]any) (any, error)) ish.HostTool {
	return ish.HostTool{
		Descriptor: ish.ToolDescriptor{Name: &name, Description: &description, Parameters: parameters},
		Handler: ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			return fn(object(arguments))
		}),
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
	handler := ish.BlockingModelHandler(func(_ context.Context, _ ish.HostModelRequest, _ *ish.ModelChunks) (ish.ModelResponse, error) {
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

// number reads a JSON number argument (callbacks decode numbers as json.Number).
func number(v any) float64 {
	switch n := v.(type) {
	case json.Number:
		f, _ := n.Float64()
		return f
	case float64:
		return n
	case int:
		return float64(n)
	}
	return 0
}

// convert moves a value between two typed shapes of the same JSON (a response member into the request that takes it).
func convert[T any](v any) (T, error) {
	var out T
	raw, err := json.Marshal(v)
	if err != nil {
		return out, err
	}
	err = json.Unmarshal(raw, &out)
	return out, err
}
