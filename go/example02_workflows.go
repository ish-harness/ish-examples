package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// addStep adds a step node whose handler is the node id.
func addStep(builder *ish.WorkflowGraphBuilder, nodeID string, join bool, maxVisits *int64) error {
	kind := ish.NodeKindStep
	node := ish.GraphNode{Id: &nodeID, Kind: &kind, Handler: &nodeID, MaxVisits: maxVisits}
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
	rows map[[2]string]ish.StorageRecord
}

// field reads one member of a record by name: its revision, or one of the members Rust does not model.
func field(record ish.StorageRecord, name string) any {
	if name == "revision" {
		if record.Revision == nil {
			return nil
		}
		return *record.Revision
	}
	return record.Extra[name]
}

// handle dispatches on the request's type: get, put, put_if, query or delete.
func (m *memoryConnector) handle(storage ish.StorageRequest, _ *ish.Cancellation) (any, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	switch request := storage.(type) {
	case ish.StorageGet:
		if row, ok := m.rows[[2]string{val(request.Collection), val(request.Key)}]; ok {
			return row, nil
		}
		return nil, nil
	case ish.StoragePut:
		m.rows[[2]string{val(request.Collection), val(request.Key)}] = val(request.Record)
		return nil, nil
	case ish.StoragePutIf:
		var revision *int64
		if current, ok := m.rows[[2]string{val(request.Collection), val(request.Key)}]; ok {
			revision = current.Revision
		}
		if fmt.Sprint(val(revision)) != fmt.Sprint(val(request.ExpectedRevision)) || (revision == nil) != (request.ExpectedRevision == nil) {
			return false, nil
		}
		m.rows[[2]string{val(request.Collection), val(request.Key)}] = val(request.Record)
		return true, nil
	case ish.StorageQuery:
		rows := []ish.StorageRecord{}
		filters, _ := request.Filters.(map[string]any)
		for id, row := range m.rows {
			if id[0] != val(request.Collection) {
				continue
			}
			match := true
			for k, v := range filters {
				if fmt.Sprint(field(row, k)) != fmt.Sprint(v) {
					match = false
				}
			}
			if match {
				rows = append(rows, row)
			}
		}
		if orderBy := val(request.OrderBy); orderBy != "" {
			sort.SliceStable(rows, func(i, j int) bool {
				a, b := fmt.Sprint(field(rows[i], orderBy)), fmt.Sprint(field(rows[j], orderBy))
				if val(request.Descending) {
					return a > b
				}
				return a < b
			})
		}
		if request.Limit != nil && int(*request.Limit) < len(rows) {
			rows = rows[:*request.Limit]
		}
		return rows, nil
	case ish.StorageDelete:
		id := [2]string{val(request.Collection), val(request.Key)}
		_, ok := m.rows[id]
		delete(m.rows, id)
		return ok, nil
	default:
		return nil, fmt.Errorf("unsupported storage request: %T", storage)
	}
}

func run02Workflows() error {
	fmt.Println("=== Example 02: Durable Workflows ===")
	client, err := ish.NewIshClient(ish.ClientOptions{})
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
		return ish.ToolHandler{}.Blocking(func(name string, arguments any, _ *ish.Cancellation) (any, error) {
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
	builder, err := ish.WorkflowGraphBuilder{}.Create(client, ish.WorkflowGraphCreateRequest{Entry: ptr("fetch_user")})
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
	graph := built.Graph

	workflow, err := ish.DurableWorkflow{}.Create(client,
		ish.PersistenceCreateRequest{Path: ptr(filepath.Join(directory, "workflow.db"))},
		ish.DurableWorkflowOptions{WorkflowId: ptr("wf_onboarding_ada_001")})
	if err != nil {
		return err
	}
	defer workflow.Close()
	request := ish.WorkflowGraphRunRequest{Graph: graph, InitialState: map[string]any{"user_id": "usr_ada"}}
	fmt.Println("PART 1: Durable onboarding pipeline with step memoization")
	run1, err := workflow.RunGraph(request, handlers, nil, nil)
	if err != nil {
		return err
	}
	fmt.Printf("Run 1 report: %v\n", object(run1.State)["report"])
	fmt.Printf("Step invocations after run 1: %s\n", counts())
	run2, err := workflow.RunGraph(request, handlers, nil, nil)
	if err != nil {
		return err
	}
	fmt.Printf("Run 2 report: %v\n", object(run2.State)["report"])
	fmt.Printf("Step invocations after replay: %s\n", counts())
	return nil
}

func runControlFlowExample(client ish.IshClient) error {
	fmt.Println("PART 2: Rust-routed fan-out, map, condition loop and connector replay")
	connector := &memoryConnector{rows: map[[2]string]ish.StorageRecord{}}
	store, err := client.OpenPersistenceConnector(
		ish.PersistenceOpenConnectorRequest{Mode: ptr(ish.WalModeMemory)},
		ish.StorageHandler{}.Blocking(connector.handle), nil)
	if err != nil {
		return err
	}
	defer store.Close()

	var mu sync.Mutex
	calls := 0
	step := func(fn func(state map[string]any) any) ish.ToolHandler {
		return ish.ToolHandler{}.Blocking(func(_ string, arguments any, _ *ish.Cancellation) (any, error) {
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

	builder, err := ish.WorkflowGraphBuilder{}.Create(client, ish.WorkflowGraphCreateRequest{Entry: ptr("start"), MaxSteps: ptr(int64(24))})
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
	mapKind := ish.NodeKindMapFanOut
	if _, err := builder.AddNode(ish.WorkflowGraphAddNodeRequest{Node: &ish.GraphNode{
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
	lt := ish.CompareOperatorLt
	if _, err := builder.AddConditional(ish.WorkflowGraphAddConditionalRequest{
		From:     ptr("verify"),
		Branches: []ish.ConditionalBranch{{When: ish.ConditionCompare{Op: &lt, Path: ptr("score"), Value: 1.0}, To: ptr("draft")}},
		Default:  ptr("END"),
	}); err != nil {
		return err
	}
	if err := builder.SetReducer(ish.WorkflowGraphSetReducerRequest{Field: ptr("ordered"), Reducer: ptr(ish.StateReducerAppend)}); err != nil {
		return err
	}
	if err := builder.SetReducer(ish.WorkflowGraphSetReducerRequest{Field: ptr("sum"), Reducer: ptr(ish.StateReducerSum)}); err != nil {
		return err
	}
	built, err := builder.Build(ish.WorkflowGraphBuildRequest{})
	if err != nil {
		return err
	}
	graph := built.Graph

	handle, err := store.HandleID()
	if err != nil {
		return err
	}
	workflow := ish.DurableWorkflow{}.Borrow(client, handle, ish.DurableWorkflowOptions{WorkflowId: ptr("wf-control-flow-example")})
	request := ish.WorkflowGraphRunRequest{Graph: graph, InitialState: map[string]any{"items": []any{"a", "b", "c"}, "score": 0}}
	first, err := workflow.RunGraph(request, handlers, nil, nil)
	if err != nil {
		return err
	}
	callsAfterFirst := calls
	replay, err := workflow.RunGraph(request, handlers, nil, nil)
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
