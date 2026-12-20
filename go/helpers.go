// Helpers shared by the Go examples: error handling, the scripted host model and canonical printing.
package main

import (
	"encoding/json"
	"fmt"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

// must returns value, or stops the example with err; main reports it as "Example error".
func must[T any](value T, err error) T {
	if err != nil {
		panic(err)
	}
	return value
}

// check stops the example with err, for calls that return only an error.
func check(err error) {
	if err != nil {
		panic(err)
	}
}

// call builds one model tool call.
func call(id, name string, arguments map[string]any) types.ToolCall {
	return types.ToolCall{ID: id, Name: name, Arguments: arguments}
}

// scripted is a host model, set as an agent's ModelHandler, that answers from a fixed list of responses, one per model turn.
func scripted(responses ...types.ModelResponse) func(types.HostModelRequest, *ish.ModelChunks) (types.ModelResponse, error) {
	var mu sync.Mutex
	next := 0
	return func(types.HostModelRequest, *ish.ModelChunks) (types.ModelResponse, error) {
		mu.Lock()
		defer mu.Unlock()
		if next >= len(responses) {
			return types.ModelResponse{}, fmt.Errorf("scripted model has no response for turn %d", next+1)
		}
		response := responses[next]
		next++
		return response, nil
	}
}

// reply is a final model answer.
func reply(content string) types.ModelResponse { return types.ModelResponse{Content: &content} }

// callsReply is a model turn that calls tools.
func callsReply(calls ...types.ToolCall) types.ModelResponse {
	return types.ModelResponse{ToolCalls: &calls}
}

// object reads a JSON value as an object.
func object(value any) map[string]any {
	m, _ := value.(map[string]any)
	return m
}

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

// number reads a JSON number argument: a function receives int64 for a whole number and float64 for one with a fraction.
func number(v any) float64 {
	switch n := v.(type) {
	case int64:
		return float64(n)
	case float64:
		return n
	}
	return 0
}
