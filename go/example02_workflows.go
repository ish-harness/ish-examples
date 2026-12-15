package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// addStep adds a step node whose handler is the node id.
func addStep(builder *ish.WorkflowGraphBuilder, nodeID string, join bool, maxVisits *int64) error {
	kind := ish.WorkflowGraphAddNodeRequestNodeKindStep
	node := ish.WorkflowGraphAddNodeRequestNode{Id: &nodeID, Kind: &kind, Handler: &nodeID, MaxVisits: maxVisits}
	if join {
		node.Join = ptr(true)
	}
	_, err := builder.AddNode(ish.WorkflowGraphAddNodeRequest{Node: &node})
	return err
}

func addEdge(builder *ish.WorkflowGraphBuilder, from, to string) error {
	_, err := builder.AddEdge(ish.WorkflowGraphAddEdgeRequest{From: &from, To: &to})
	return err
}

// stateOf reads the workflow state a step receives.
func stateOf(arguments any) map[string]any {
	state := object(arguments)
	if state == nil {
		state = map[string]any{}
	}
	return state
}

// withState returns the state extended by the fields of update.
func withState(state, update map[string]any) map[string]any {
	next := map[string]any{}
	for k, v := range state {
		next[k] = v
	}
	for k, v := range update {
		next[k] = v
	}
	return next
}

// memoryConnector is an example host storage adapter; Rust retains WAL and workflow semantics.
type memoryConnector struct {
	mu   sync.Mutex
	rows map[[2]string]map[string]any
}

func copyRow(row map[string]any) map[string]any { return withState(row, nil) }

// handle dispatches on the request's op: get, put, put_if, query or delete.
func (m *memoryConnector) handle(_ context.Context, storage ish.StorageRequest) (any, error) {
	raw, err := json.Marshal(storage)
	if err != nil {
		return nil, err
	}
	var request map[string]any
	if err := json.Unmarshal(raw, &request); err != nil {
		return nil, err
	}
	collection, _ := request["collection"].(string)
	key, _ := request["key"].(string)
	record, _ := request["record"].(map[string]any)
	m.mu.Lock()
	defer m.mu.Unlock()
	switch op, _ := request["op"].(string); op {
	case "get":
		if row, ok := m.rows[[2]string{collection, key}]; ok {
			return copyRow(row), nil
		}
		return nil, nil
	case "put":
		m.rows[[2]string{collection, key}] = copyRow(record)
		return nil, nil
	case "put_if":
		revision := any(nil)
		if current, ok := m.rows[[2]string{collection, key}]; ok {
			revision = current["revision"]
		}
		if fmt.Sprint(revision) != fmt.Sprint(request["expected_revision"]) {
			return false, nil
		}
		m.rows[[2]string{collection, key}] = copyRow(record)
		return true, nil
	case "query":
		filters, _ := request["filters"].(map[string]any)
		rows := []map[string]any{}
		for id, row := range m.rows {
			if id[0] != collection {
				continue
			}
			match := true
			for k, v := range filters {
				if fmt.Sprint(row[k]) != fmt.Sprint(v) {
					match = false
				}
			}
			if match {
				rows = append(rows, copyRow(row))
			}
		}
		return rows, nil
	case "delete":
		_, ok := m.rows[[2]string{collection, key}]
		delete(m.rows, [2]string{collection, key})
		return ok, nil
	default:
		return nil, fmt.Errorf("unsupported storage request: %s", raw)
	}
}

func run02Workflows() error {
	fmt.Println("=== Example 02: Durable Workflows ===")
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()

	directory, err := os.MkdirTemp("", "ish-workflow-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	if err := runOnboarding(client, directory); err != nil {
		return err
	}
	return runControlFlowExample(client)
}

func runOnboarding(client ish.IshClient, directory string) error {
	callCount := map[string]int{}
	order := []string{"fetch_user", "enrich_profile", "generate_report"}
	counts := func() string {
		parts := make([]string, 0, len(order))
		for _, name := range order {
			parts = append(parts, fmt.Sprintf("%s=%d", name, callCount[name]))
		}
		return strings.Join(parts, " ")
	}
	// Step handlers receive the step name and the workflow state and return the next state.
	step := func(fn func(state map[string]any) map[string]any) ish.ToolHandler {
		return ish.BlockingToolHandler(func(_ context.Context, name string, arguments any) (any, error) {
			callCount[name]++
			state := stateOf(arguments)
			return withState(state, fn(state)), nil
		})
	}
	handlers := map[string]ish.ToolHandler{
		"fetch_user": step(func(map[string]any) map[string]any {
			return map[string]any{"name": "Ada Lovelace", "role": "Mathematician"}
		}),
		"enrich_profile": step(func(map[string]any) map[string]any {
			return map[string]any{"projects": []any{"Analytical Engine", "First Algorithm"}, "verified": true}
		}),
		"generate_report": step(func(state map[string]any) map[string]any {
			projects := []string{}
			for _, p := range state["projects"].([]any) {
				projects = append(projects, p.(string))
			}
			return map[string]any{"report": fmt.Sprintf("Report for %v (%v): verified=%v, projects=%s",
				state["name"], state["role"], state["verified"], strings.Join(projects, ", "))}
		}),
	}

	// Rust runs the steps in order, feeding each output into the next step.
	builder, err := ish.CreateWorkflowGraphBuilder(client, ish.WorkflowGraphCreateRequest{Entry: ptr("fetch_user")})
	if err != nil {
		return err
	}
	for _, name := range order {
		if err := addStep(builder, name, false, nil); err != nil {
			return err
		}
	}
	for _, edge := range [][2]string{{"fetch_user", "enrich_profile"}, {"enrich_profile", "generate_report"}, {"generate_report", "END"}} {
		if err := addEdge(builder, edge[0], edge[1]); err != nil {
			return err
		}
	}
	built, err := builder.Build(ish.WorkflowGraphBuildRequest{})
	if err != nil {
		return err
	}
	builder.Close()
	graph, err := convert[ish.WorkflowGraph](built.Graph)
	if err != nil {
		return err
	}

	workflow, err := ish.CreateDurableWorkflow(client,
		ish.PersistenceCreateRequest{Path: ptr(filepath.Join(directory, "workflow.db"))},
		ish.DurableWorkflowOptions{WorkflowId: ptr("wf_onboarding_ada_001")})
	if err != nil {
		return err
	}
	defer workflow.Close()
	ctx := context.Background()
	request := ish.WorkflowGraphRunRequest{Graph: &graph, InitialState: map[string]any{"user_id": "usr_ada"}}
	fmt.Println("PART 1: Durable onboarding pipeline with step memoization")
	run1, err := workflow.RunGraph(ctx, request, handlers, nil)
	if err != nil {
		return err
	}
	fmt.Printf("Run 1 report: %v\n", object(run1.State)["report"])
	fmt.Printf("Step invocations after run 1: %s\n", counts())
	run2, err := workflow.RunGraph(ctx, request, handlers, nil)
	if err != nil {
		return err
	}
	fmt.Printf("Run 2 report: %v\n", object(run2.State)["report"])
	fmt.Printf("Step invocations after replay: %s\n", counts())
	return nil
}

func runControlFlowExample(client ish.IshClient) error {
	fmt.Println("PART 2: Rust-routed fan-out, map, condition loop and connector replay")
	connector := &memoryConnector{rows: map[[2]string]map[string]any{}}
	store, err := client.OpenPersistenceConnector(
		ish.PersistenceOpenConnectorRequest{Mode: ptr(ish.PersistenceOpenConnectorRequestModeMemory)},
		ish.BlockingStorageHandler(connector.handle), nil)
	if err != nil {
		return err
	}
	defer store.Close()

	var mu sync.Mutex
	calls := 0
	step := func(fn func(state map[string]any) any) ish.ToolHandler {
		return ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			mu.Lock()
			calls++
			mu.Unlock()
			return fn(stateOf(arguments)), nil
		})
	}
	noop := step(func(map[string]any) any { return map[string]any{} })
	handlers := map[string]ish.ToolHandler{
		"start": noop,
		"left":  step(func(map[string]any) any { return map[string]any{"ordered": []any{"left"}, "sum": 1} }),
		"right": step(func(map[string]any) any { return map[string]any{"ordered": []any{"right"}, "sum": 2} }),
		"join":  noop,
		"map":   step(func(state map[string]any) any { return state["item"] }),
		"draft": step(func(state map[string]any) any {
			return map[string]any{"score": number(state["score"]) + 0.5}
		}),
		"verify": noop,
	}

	builder, err := ish.CreateWorkflowGraphBuilder(client, ish.WorkflowGraphCreateRequest{Entry: ptr("start"), MaxSteps: ptr(int64(24))})
	if err != nil {
		return err
	}
	defer builder.Close()
	for _, node := range []struct {
		id        string
		join      bool
		maxVisits *int64
	}{{"start", false, nil}, {"left", false, nil}, {"right", false, nil}, {"join", true, nil}} {
		if err := addStep(builder, node.id, node.join, node.maxVisits); err != nil {
			return err
		}
	}
	mapKind := ish.WorkflowGraphAddNodeRequestNodeKindMapFanOut
	if _, err := builder.AddNode(ish.WorkflowGraphAddNodeRequest{Node: &ish.WorkflowGraphAddNodeRequestNode{
		Id: ptr("map"), Kind: &mapKind, Handler: ptr("map"), ItemsPath: ptr("items"), OutputKey: ptr("mapped"), MaxConcurrency: ptr(int64(2)),
	}}); err != nil {
		return err
	}
	if err := addStep(builder, "draft", false, ptr(int64(4))); err != nil {
		return err
	}
	if err := addStep(builder, "verify", false, nil); err != nil {
		return err
	}
	if err := builder.AddParallel(ish.WorkflowGraphAddParallelRequest{From: ptr("start"), Targets: []string{"left", "right"}}); err != nil {
		return err
	}
	for _, edge := range [][2]string{{"left", "join"}, {"right", "join"}, {"join", "map"}, {"map", "draft"}, {"draft", "verify"}} {
		if err := addEdge(builder, edge[0], edge[1]); err != nil {
			return err
		}
	}
	lt := ish.ConditionCompareOpLt
	if _, err := builder.AddConditional(ish.WorkflowGraphAddConditionalRequest{
		From:     ptr("verify"),
		Branches: []ish.ConditionalBranch{{When: ish.ConditionCompare{Op: &lt, Path: ptr("score"), Value: 1.0}, To: ptr("draft")}},
		Default:  ptr("END"),
	}); err != nil {
		return err
	}
	if err := builder.SetReducer(ish.WorkflowGraphSetReducerRequest{Field: ptr("ordered"), Reducer: ptr(ish.WorkflowGraphSetReducerRequestReducerAppend)}); err != nil {
		return err
	}
	if err := builder.SetReducer(ish.WorkflowGraphSetReducerRequest{Field: ptr("sum"), Reducer: ptr(ish.WorkflowGraphSetReducerRequestReducerSum)}); err != nil {
		return err
	}
	built, err := builder.Build(ish.WorkflowGraphBuildRequest{})
	if err != nil {
		return err
	}
	graph, err := convert[ish.WorkflowGraph](built.Graph)
	if err != nil {
		return err
	}

	handle, err := store.HandleID()
	if err != nil {
		return err
	}
	workflow := ish.BorrowDurableWorkflow(client, handle, ish.DurableWorkflowOptions{WorkflowId: ptr("wf-control-flow-example")})
	request := ish.WorkflowGraphRunRequest{Graph: &graph, InitialState: map[string]any{"items": []any{"a", "b", "c"}, "score": 0}}
	first, err := workflow.RunGraph(context.Background(), request, handlers, nil)
	if err != nil {
		return err
	}
	callsAfterFirst := calls
	replay, err := workflow.RunGraph(context.Background(), request, handlers, nil)
	if err != nil {
		return err
	}
	state := object(first.State)
	if canonical(state["mapped"]) != `["a","b","c"]` || canonical(state["ordered"]) != `["left","right"]` || canonical(state["score"]) != "1" ||
		canonical(replay.State) != canonical(first.State) || calls != callsAfterFirst {
		return fmt.Errorf("workflow replay changed state or called steps again")
	}
	fmt.Println("Connector-backed run:", canonical(first.State))
	fmt.Println("Replay callback additions:", calls-callsAfterFirst)
	return nil
}
