// Example 02: durable workflows. A Graph of plain-function nodes runs on a Workflow, which memoizes every step, and a
// second graph routes fan-out, a map, a condition loop and reducers in an in-memory Workflow.
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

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

func run02Workflows() {
	fmt.Println("=== Example 02: Durable Workflows ===")
	directory := must(os.MkdirTemp("", "ish-workflow-demo-"))
	defer os.RemoveAll(directory)
	runOnboarding(directory)
	runControlFlowExample()
}

func runOnboarding(directory string) {
	callCount := map[string]int{}
	order := []string{"fetch_user", "enrich_profile", "generate_report"}
	counts := func() string {
		parts := make([]string, 0, len(order))
		for _, name := range order {
			parts = append(parts, fmt.Sprintf("%s=%d", name, callCount[name]))
		}
		return strings.Join(parts, " ")
	}
	// A node function receives the workflow state and returns the next state.
	step := func(name string, fn func(state map[string]any) map[string]any) func(map[string]any, *ish.Cancellation) (any, error) {
		return func(state map[string]any, _ *ish.Cancellation) (any, error) {
			callCount[name]++
			return withState(state, fn(state)), nil
		}
	}
	steps := map[string]func(map[string]any, *ish.Cancellation) (any, error){
		"fetch_user": step("fetch_user", func(map[string]any) map[string]any {
			return map[string]any{"name": "Ada Lovelace", "role": "Mathematician"}
		}),
		"enrich_profile": step("enrich_profile", func(map[string]any) map[string]any {
			return map[string]any{"projects": []any{"Analytical Engine", "First Algorithm"}, "verified": true}
		}),
		"generate_report": step("generate_report", func(state map[string]any) map[string]any {
			projects := []string{}
			for _, p := range state["projects"].([]any) {
				projects = append(projects, p.(string))
			}
			return map[string]any{"report": fmt.Sprintf("Report for %v (%v): verified=%v, projects=%s",
				state["name"], state["role"], state["verified"], strings.Join(projects, ", "))}
		}),
	}

	// Rust runs the steps in order, feeding each output into the next step.
	graph := must(ish.NewGraph(ish.GraphOptions{Entry: new("fetch_user")}))
	defer graph.Close()
	for _, name := range order {
		must(graph.AddNode(name, steps[name]))
	}
	for _, edge := range [][2]string{{"fetch_user", "enrich_profile"}, {"enrich_profile", "generate_report"}, {"generate_report", "END"}} {
		must(graph.AddEdge(edge[0], edge[1]))
	}

	workflow := must(ish.NewWorkflow("wf_onboarding_ada_001", ish.WorkflowOptions{Path: filepath.Join(directory, "workflow.db")}))
	defer workflow.Close()
	initialState := map[string]any{"user_id": "usr_ada"}
	fmt.Println("PART 1: Durable onboarding pipeline with step memoization")
	run1 := must(workflow.RunGraph(graph, initialState))
	fmt.Printf("Run 1 report: %v\n", object(run1.State)["report"])
	fmt.Printf("Step invocations after run 1: %s\n", counts())
	run2 := must(workflow.RunGraph(graph, initialState))
	fmt.Printf("Run 2 report: %v\n", object(run2.State)["report"])
	fmt.Printf("Step invocations after replay: %s\n", counts())
}

func runControlFlowExample() {
	fmt.Println("PART 2: Rust-routed fan-out, map, condition loop and replay")
	var mu sync.Mutex
	calls := 0
	step := func(fn func(state map[string]any) any) func(map[string]any, *ish.Cancellation) (any, error) {
		return func(state map[string]any, _ *ish.Cancellation) (any, error) {
			mu.Lock()
			calls++
			mu.Unlock()
			return fn(state), nil
		}
	}
	noop := step(func(map[string]any) any { return map[string]any{} })

	graph := must(ish.NewGraph(ish.GraphOptions{Entry: new("start"), MaxSteps: new(24)}))
	defer graph.Close()
	must(graph.AddNode("start", noop))
	must(graph.AddNode("left", step(func(map[string]any) any { return map[string]any{"ordered": []any{"left"}, "sum": 1} })))
	must(graph.AddNode("right", step(func(map[string]any) any { return map[string]any{"ordered": []any{"right"}, "sum": 2} })))
	must(graph.AddNodeWith("join", noop, types.WorkflowGraphAddNodeRequest{Join: true}))
	must(graph.AddNodeWith("map", step(func(state map[string]any) any { return state["item"] }),
		types.WorkflowGraphAddNodeRequest{Kind: new(types.NodeKindMapFanOut), ItemsPath: "items", OutputKey: new("mapped"), MaxConcurrency: new(2)}))
	must(graph.AddNodeWith("draft", step(func(state map[string]any) any {
		return map[string]any{"score": number(state["score"]) + 0.5}
	}), types.WorkflowGraphAddNodeRequest{MaxVisits: new(4)}))
	must(graph.AddNode("verify", noop))
	check(graph.AddParallel("start", []string{"left", "right"}))
	for _, edge := range [][2]string{{"left", "join"}, {"right", "join"}, {"join", "map"}, {"map", "draft"}, {"draft", "verify"}} {
		must(graph.AddEdge(edge[0], edge[1]))
	}
	must(graph.AddBranch("verify",
		[]types.ConditionalBranch{{When: types.ConditionCompare{Op: types.CompareOperatorLt, Path: "score", Value: new(any(1.0))}, To: "draft"}},
		"END"))
	check(graph.SetReducer("ordered", types.StateReducerAppend))
	check(graph.SetReducer("sum", types.StateReducerSum))

	workflow := must(ish.NewWorkflow("wf-control-flow-example", ish.WorkflowOptions{}))
	defer workflow.Close()
	initialState := map[string]any{"items": []any{"a", "b", "c"}, "score": 0}
	first := must(workflow.RunGraph(graph, initialState))
	callsAfterFirst := calls
	replay := must(workflow.RunGraph(graph, initialState))
	state := object(first.State)
	if canonical(state["mapped"]) != `["a","b","c"]` || canonical(state["ordered"]) != `["left","right"]` || canonical(state["score"]) != "1" ||
		canonical(replay.State) != canonical(first.State) || calls != callsAfterFirst {
		panic(fmt.Errorf("workflow replay changed state or called steps again"))
	}
	fmt.Println("Graph run:", canonical(first.State))
	fmt.Println("Replay callback additions:", calls-callsAfterFirst)
}
