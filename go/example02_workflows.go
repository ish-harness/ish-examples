package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// number reads a JSON number that may arrive as float64 or json.Number.
func number(v any) float64 {
	switch n := v.(type) {
	case float64:
		return n
	case json.Number:
		f, _ := n.Float64()
		return f
	case int:
		return float64(n)
	}
	return 0
}

func run02Workflows() error {
	fmt.Println("=== Example 02: Durable Workflows ===")
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	directory, err := os.MkdirTemp("", "ish-workflow-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	persistence, err := ish.NewPersistenceStore(client, ish.PersistenceCreateRequest{Path: ptr(filepath.Join(directory, "workflow.db"))})
	if err != nil {
		return err
	}
	err = runOnboarding(client, persistence)
	persistence.Close()
	if err != nil {
		return err
	}
	return runWorkflowControlFlow(client)
}

func runOnboarding(client *ish.Client, persistence *ish.PersistenceStore) error {
	counts := map[string]int{}
	order := []string{"fetch_user", "enrich_profile", "generate_report"}
	summary := func() string {
		parts := make([]string, 0, len(order))
		for _, name := range order {
			parts = append(parts, fmt.Sprintf("%s=%d", name, counts[name]))
		}
		return strings.Join(parts, " ")
	}
	// Step callbacks receive the workflow state and return the next state.
	step := func(name string, fn func(state map[string]any) map[string]any) ish.ExecutorHandler {
		return ish.ExecutorFunc(func(_ context.Context, input any) (any, error) {
			counts[name]++
			state, _ := input.(map[string]any)
			next := map[string]any{}
			for k, v := range state {
				next[k] = v
			}
			for k, v := range fn(state) {
				next[k] = v
			}
			return next, nil
		})
	}
	workflow, err := ish.NewDurableWorkflow(client, "wf_onboarding_ada_001", ish.PersistenceCreateRequest{}, persistence)
	if err != nil {
		return err
	}
	// Rust runs the steps in order, feeding each output into the next step.
	workflow.Entry("fetch_user").
		AddStep("fetch_user", step("fetch_user", func(map[string]any) map[string]any {
			return map[string]any{"name": "Ada Lovelace", "role": "Mathematician"}
		}), nil).
		AddStep("enrich_profile", step("enrich_profile", func(map[string]any) map[string]any {
			return map[string]any{"projects": []any{"Analytical Engine", "First Algorithm"}, "verified": true}
		}), nil).
		AddStep("generate_report", step("generate_report", func(state map[string]any) map[string]any {
			projects := []string{}
			for _, p := range state["projects"].([]any) {
				projects = append(projects, p.(string))
			}
			return map[string]any{"report": fmt.Sprintf("Report for %v (%v): verified=%v, projects=%s",
				state["name"], state["role"], state["verified"], strings.Join(projects, ", "))}
		}), nil).
		AddEdge("fetch_user", "enrich_profile").
		AddEdge("enrich_profile", "generate_report").
		AddEdge("generate_report", "END")

	ctx := context.Background()
	fmt.Println("PART 1: Durable onboarding pipeline with step memoization")
	run1, err := workflow.Run(ctx, map[string]any{"user_id": "usr_ada"})
	if err != nil {
		return err
	}
	fmt.Printf("Run 1 report: %v\n", run1.State.(map[string]any)["report"])
	fmt.Printf("Step invocations after run 1: %s\n", summary())
	run2, err := workflow.Run(ctx, map[string]any{"user_id": "usr_ada"})
	if err != nil {
		return err
	}
	fmt.Printf("Run 2 report: %v\n", run2.State.(map[string]any)["report"])
	fmt.Printf("Step invocations after replay: %s\n", summary())
	return nil
}

type exampleMemoryConnector struct {
	mu   sync.Mutex
	rows map[string]map[string]any
}

func newExampleMemoryConnector() *exampleMemoryConnector {
	return &exampleMemoryConnector{rows: map[string]map[string]any{}}
}
func (m *exampleMemoryConnector) id(collection, key string) string { return collection + "\x00" + key }
func (m *exampleMemoryConnector) Get(collection, key string) (map[string]any, bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	row, ok := m.rows[m.id(collection, key)]
	return row, ok, nil
}
func (m *exampleMemoryConnector) Put(collection, key string, row map[string]any) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	copied := map[string]any{}
	for k, v := range row {
		copied[k] = v
	}
	m.rows[m.id(collection, key)] = copied
	return nil
}
func (m *exampleMemoryConnector) PutIf(collection, key string, row map[string]any, expected *uint64) (bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	id := m.id(collection, key)
	current, exists := m.rows[id]
	if expected == nil {
		if exists {
			return false, nil
		}
	} else {
		if !exists {
			return false, nil
		}
		// Records are decoded with UseNumber, so "revision" holds a json.Number.
		revision, ok := current["revision"].(json.Number)
		if !ok {
			return false, nil
		}
		n, err := strconv.ParseUint(revision.String(), 10, 64)
		if err != nil || n != *expected {
			return false, nil
		}
	}
	copied := map[string]any{}
	for k, v := range row {
		copied[k] = v
	}
	m.rows[id] = copied
	return true, nil
}

// Scan returns every row in the collection; Rust applies filters, ordering and limits.
func (m *exampleMemoryConnector) Scan(collection string) ([]map[string]any, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rows := []map[string]any{}
	for id, row := range m.rows {
		if len(id) < len(collection)+1 || id[:len(collection)+1] != collection+"\x00" {
			continue
		}
		copied := map[string]any{}
		for k, v := range row {
			copied[k] = v
		}
		rows = append(rows, copied)
	}
	return rows, nil
}
func (m *exampleMemoryConnector) Delete(collection, key string) (bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	id := m.id(collection, key)
	_, ok := m.rows[id]
	delete(m.rows, id)
	return ok, nil
}

func runWorkflowControlFlow(client *ish.Client) error {
	fmt.Println("PART 2: Rust-routed fan-out, map, condition loop and connector replay")
	ctx := context.Background()
	mode := ish.PersistenceOpenConnectorRequestModeMemory
	overflow := ish.PersistenceOpenConnectorRequestOverflowPolicyReject
	store, err := client.OpenStorageConnector(ctx, ish.PersistenceOpenConnectorRequest{
		Mode: &mode, Capacity: ptr(int64(128)), OverflowPolicy: &overflow,
	}, newExampleMemoryConnector())
	if err != nil {
		return err
	}
	defer store.Close()

	var calls atomic.Int32
	step := func(fn func(state map[string]any) any) ish.ExecutorHandler {
		return ish.ExecutorFunc(func(_ context.Context, input any) (any, error) {
			calls.Add(1)
			state, _ := input.(map[string]any)
			return fn(state), nil
		})
	}
	noop := step(func(map[string]any) any { return map[string]any{} })
	workflow, err := ish.NewDurableWorkflow(client, "wf-control-flow-example", ish.PersistenceCreateRequest{}, store)
	if err != nil {
		return err
	}
	defer workflow.Close()
	workflow.Entry("start").MaxSteps(24).
		AddStep("start", noop, nil).
		AddStep("left", step(func(map[string]any) any { return map[string]any{"ordered": []any{"left"}, "sum": 1} }), nil).
		AddStep("right", step(func(map[string]any) any { return map[string]any{"ordered": []any{"right"}, "sum": 2} }), nil).
		AddJoinStep("join", noop, nil).
		AddMapStep("map", step(func(state map[string]any) any {
			time.Sleep(2 * time.Millisecond)
			return state["item"]
		}), "items", "mapped", 2, nil).
		AddStep("draft", step(func(state map[string]any) any {
			return map[string]any{"score": number(state["score"]) + 0.5}
		}), &ish.WorkflowStepOptions{MaxVisits: ptr(int64(4))}).
		AddStep("verify", noop, nil).
		AddParallel("start", "left", "right").
		AddEdge("left", "join").AddEdge("right", "join").
		AddEdge("join", "map").AddEdge("map", "draft").AddEdge("draft", "verify").
		AddConditional("verify", []ish.ConditionalBranch{{When: ish.ConditionLt("score", 1.0), To: "draft"}}, "END").
		SetReducer("ordered", ish.StateReducerAppend).SetReducer("sum", ish.StateReducerSum)

	initial := map[string]any{"items": []any{"a", "b", "c"}, "score": 0.0}
	first, err := workflow.Run(ctx, initial)
	if err != nil {
		return err
	}
	after := calls.Load()
	replay, err := workflow.Run(ctx, initial)
	if err != nil {
		return err
	}
	if !reflect.DeepEqual(first.State, replay.State) || calls.Load() != after {
		return fmt.Errorf("workflow replay changed state or called steps again")
	}
	fmt.Printf("Connector-backed run: %s\nReplay callback additions: %d\n", canonical(first.State), calls.Load()-after)
	return nil
}
