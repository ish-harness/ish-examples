package main

import (
	"encoding/json"
	"fmt"
	"reflect"
	"sort"
	"sync"
	"sync/atomic"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run02Workflows() error {
	fmt.Println("=== Example 02: Durable Workflows ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	wf, err := ish.NewDurableWorkflow(client, "wf-data-pipeline-go", "")
	if err != nil {
		return err
	}
	defer wf.Close()

	step1, err := wf.RunStep(
		"extract_data",
		"crypto.sha256",
		map[string]any{"text": "raw_records"},
		nil, "", nil, nil, nil, nil, nil,
	)
	if err != nil {
		return err
	}
	fmt.Printf("Step 1 extract_data result: %v\n", step1["output"])

	step2, err := wf.RunStep(
		"transform_data",
		"crypto.sha256",
		map[string]any{"text": fmt.Sprintf("%v", step1["output"])},
		nil, "", nil, nil, nil, nil, nil,
	)
	if err != nil {
		return err
	}
	fmt.Printf("Step 2 transform_data result: %v\n", step2["output"])

	steps, err := wf.Steps()
	if err != nil {
		return err
	}
	fmt.Printf("Workflow Steps Recorded: %d\n", len(steps))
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
		revision, _ := current["revision"].(float64)
		if uint64(revision) != *expected {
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
func (m *exampleMemoryConnector) Query(collection string, filters map[string]any, orderBy *string, descending bool, limit *int) ([]map[string]any, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rows := []map[string]any{}
	for id, row := range m.rows {
		if len(id) < len(collection)+1 || id[:len(collection)+1] != collection+"\x00" {
			continue
		}
		match := true
		for k, v := range filters {
			if row[k] != v {
				match = false
				break
			}
		}
		if match {
			copied := map[string]any{}
			for k, v := range row {
				copied[k] = v
			}
			rows = append(rows, copied)
		}
	}
	if orderBy != nil {
		sort.SliceStable(rows, func(i, j int) bool {
			a, b := fmt.Sprint(rows[i][*orderBy]), fmt.Sprint(rows[j][*orderBy])
			if descending {
				return a > b
			}
			return a < b
		})
	}
	if limit != nil && len(rows) > *limit {
		rows = rows[:*limit]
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

func runWorkflowControlFlow(client *ish.IshClient) error {
	fmt.Println("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===")
	store, err := ish.NewConnectorPersistenceStore(client, newExampleMemoryConnector(), "Memory", 128, "Reject")
	if err != nil {
		return err
	}
	defer store.Close()
	wf, err := ish.NewDurableWorkflowWithStore(client, "wf-control-flow-example", store)
	if err != nil {
		return err
	}
	defer wf.Close()
	wf.Entry("start").MaxSteps(24)
	wf.AddStep("start", "noop").AddStep("left", "left").AddStep("right", "right")
	wf.AddJoinStep("join", "noop").AddMapStep("map", "map_item", "items", "mapped", 2)
	wf.AddStepWithOptions("draft", "increment", map[string]any{"max_visits": 4}).AddStep("verify", "noop")
	wf.AddParallel("start", "left", "right").AddEdge("left", "join").AddEdge("right", "join")
	wf.AddEdge("join", "map").AddEdge("map", "draft").AddEdge("draft", "verify")
	wf.AddConditional("verify", []ish.WorkflowBranch{{When: ish.ConditionLt("score", 1.0), To: "draft"}}, "END")
	wf.SetReducer("ordered", "append").SetReducer("sum", "sum")
	var calls atomic.Int32
	handle := func(name string, state map[string]any) (any, error) {
		calls.Add(1)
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
	initial := map[string]any{"items": []any{"a", "b", "c"}, "score": 0.0}
	first, err := wf.Run(initial, handle)
	if err != nil {
		return err
	}
	after := calls.Load()
	replay, err := wf.Run(initial, handle)
	if err != nil {
		return err
	}
	if !reflect.DeepEqual(first["state"], replay["state"]) || calls.Load() != after {
		return fmt.Errorf("workflow replay changed state or called steps again")
	}
	fmt.Printf("Connector-backed run: %v\nReplay callback additions: %d\n", first["state"], calls.Load()-after)
	return nil
}
