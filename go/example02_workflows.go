package main

import (
	"context"
	"encoding/json"
	"fmt"
	"reflect"
	"strconv"
	"sync"
	"sync/atomic"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run02Workflows() error {
	fmt.Println("=== Example 02: Durable Workflows ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	store, err := ish.NewPersistenceStore(client, ish.PersistenceCreateRequest{})
	if err != nil {
		return err
	}
	defer store.Close()
	const workflowID = "wf-data-pipeline-go"

	step1, err := client.WorkflowRunStep(ish.WorkflowRunStepRequest{
		Handle:     store.Handle,
		WorkflowId: new(workflowID),
		StepName:   new("extract_data"),
		Operation:  "crypto.sha256",
		Input:      map[string]any{"text": "raw_records"},
	})
	if err != nil {
		return err
	}
	fmt.Printf("Step 1 extract_data result: %v\n", step1.Output)

	step2, err := client.WorkflowRunStep(ish.WorkflowRunStepRequest{
		Handle:     store.Handle,
		WorkflowId: new(workflowID),
		StepName:   new("transform_data"),
		Operation:  "crypto.sha256",
		Input:      map[string]any{"text": fmt.Sprintf("%v", step1.Output)},
	})
	if err != nil {
		return err
	}
	fmt.Printf("Step 2 transform_data result: %v\n", step2.Output)

	steps, err := store.GetWorkflowSteps(ish.PersistenceWorkflowStepsRequest{WorkflowId: new(workflowID)})
	if err != nil {
		return err
	}
	fmt.Printf("Workflow Steps Recorded: %d\n", len(steps.Steps))
	if err := runWorkflowControlFlow(client); err != nil {
		return err
	}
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
	fmt.Println("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===")
	ctx := context.Background()
	mode := ish.PersistenceOpenConnectorRequestModeMemory
	overflow := ish.PersistenceOpenConnectorRequestOverflowPolicyReject
	store, err := client.OpenStorageConnector(ctx, ish.PersistenceOpenConnectorRequest{
		Mode: &mode, Capacity: new(int64(128)), OverflowPolicy: &overflow,
	}, newExampleMemoryConnector())
	if err != nil {
		return err
	}
	defer store.Close()
	stepKind := ish.GraphNodeKindStep
	mapKind := ish.GraphNodeKindMapFanOut
	graph := ish.NewWorkflowGraphBuilder().Entry("start").MaxSteps(24).
		AddStep("start", "noop").AddStep("left", "left").AddStep("right", "right").
		AddNode(ish.GraphNode{Id: "join", Handler: "noop", Kind: &stepKind, Join: new(true)}).
		AddNode(ish.GraphNode{Id: "map", Handler: "map_item", Kind: &mapKind, ItemsPath: new("items"), OutputKey: new("mapped"), MaxConcurrency: new(int64(2))}).
		AddNode(ish.GraphNode{Id: "draft", Handler: "increment", Kind: &stepKind, MaxVisits: new(int64(4))}).AddStep("verify", "noop").
		AddParallelEdge("start", "left", "right").AddEdge("left", "join").AddEdge("right", "join").
		AddEdge("join", "map").AddEdge("map", "draft").AddEdge("draft", "verify").
		SetConditionalEdge("verify", ish.ConditionalEdges{
			Branches: []ish.ConditionalBranch{{When: ish.ConditionLt("score", 1.0), To: "draft"}},
			Default:  "END",
		}).
		SetReducer("ordered", ish.StateReducerAppend).SetReducer("sum", ish.StateReducerSum).
		Build()
	var calls atomic.Int32
	handle := func(_ context.Context, name string, input any) (any, error) {
		calls.Add(1)
		state, _ := input.(map[string]any)
		switch name {
		case "left":
			return map[string]any{"ordered": []any{"left"}, "sum": 1}, nil
		case "right":
			return map[string]any{"ordered": []any{"right"}, "sum": 2}, nil
		case "map_item":
			return state["item"], nil
		case "increment":
			var score float64
			switch v := state["score"].(type) {
			case float64:
				score = v
			case json.Number:
				score, _ = v.Float64()
			}
			return map[string]any{"score": score + 0.5}, nil
		default:
			return map[string]any{}, nil
		}
	}
	req := ish.WorkflowGraphRunRequest{
		Graph:        graph,
		Handle:       store.Handle,
		WorkflowId:   "wf-control-flow-example",
		InitialState: map[string]any{"items": []any{"a", "b", "c"}, "score": 0.0},
	}
	first, err := client.WorkflowGraphRunHandlers(ctx, req, nil, ish.StepFunc(handle))
	if err != nil {
		return err
	}
	after := calls.Load()
	replay, err := client.WorkflowGraphRunHandlers(ctx, req, nil, ish.StepFunc(handle))
	if err != nil {
		return err
	}
	if !reflect.DeepEqual(first.State, replay.State) || calls.Load() != after {
		return fmt.Errorf("workflow replay changed state or called steps again")
	}
	fmt.Printf("Connector-backed run: %v\nReplay callback additions: %d\n", first.State, calls.Load()-after)
	return nil
}
