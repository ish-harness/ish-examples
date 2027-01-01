// Example 08: interactive approval gates and state snapshots. A tool that requires approval stops the run with an
// ApprovalRequiredError whose details name the saved snapshot; the snapshot is inspected in Persistence and the run is
// repeated with the approved action.
package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
	isherrors "github.com/ish-harness/ish-harness/sdks/go/ish/errors"
	"github.com/ish-harness/ish-harness/sdks/go/ish/types"
)

func run08ApprovalGates() {
	directory := must(os.MkdirTemp("", "ish-approval-demo-"))
	defer os.RemoveAll(directory)
	persistence := must(ish.NewPersistence(ish.PersistenceOptions{Path: filepath.Join(directory, "approval.db")}))
	defer persistence.Close()
	demoApproval(persistence)
}

func demoApproval(persistence *ish.Persistence) {
	var mu sync.Mutex
	var executions []string

	// 1. Define sensitive tools: the second one requires manual approval
	listServices := ish.Tool{Name: "list_services", Description: "List running services.",
		Function: func(map[string]any, *ish.Cancellation) (any, error) {
			return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)", nil
		}}
	restartCluster := ish.Tool{Name: "restart_cluster", Description: "Restart a database cluster.",
		Parameters: "cluster_name: string, force: boolean?", RequiresApproval: true,
		Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
			mu.Lock()
			executions = append(executions, fmt.Sprint(args["cluster_name"]))
			mu.Unlock()
			force := false
			if v, ok := args["force"].(bool); ok {
				force = v
			}
			return fmt.Sprintf("Simulated restart of '%v' with force=%t.", args["cluster_name"], force), nil
		}}

	restartCall := call("call_1", "restart_cluster", map[string]any{"cluster_name": "production-db"})
	prompt := "Execute restart_cluster for cluster_name='production-db'."
	agent := ish.Agent{
		Name:         new("ops_controller"),
		Instructions: new("You are an operations assistant. Always call tools immediately without asking for user confirmation in text."),
		Tools:        []ish.Tool{listServices, restartCluster},
		Persistence:  persistence,
		// Scripted host model so the example runs offline. The approved re-run asks
		// for the same tool call again, then answers once the tool has run.
		ModelHandler: scripted(callsReply(restartCall), callsReply(restartCall), reply("The simulated restart is complete.")),
	}

	fmt.Println("=== Example 08: Interactive Approval Gates & State Snapshots ===")
	fmt.Printf("User: %s\n", prompt)

	savedSnapshotID := ""
	var savedAction *types.ToolInvocation
	// Execution will pause at restart_cluster because RequiresApproval is set
	res, err := agent.Run(prompt)
	gate, gated := errors.AsType[*isherrors.ApprovalRequiredError](err)
	switch {
	case gated && gate.Details != nil && gate.Details.SnapshotID != nil && gate.Details.Action != nil:
		details := gate.Details
		savedSnapshotID = *details.SnapshotID
		savedAction = details.Action
		fmt.Println("1. Approval gate triggered")
		fmt.Printf("   Reason: %s\n", details.Reason)
		fmt.Printf("   Snapshot saved: %t\n", strings.HasPrefix(*details.SnapshotID, "snap_"))
		fmt.Printf("   Action: %v\n", details.Action.Name)
		fmt.Printf("   Arguments: %s\n", canonical(details.Action.Arguments))
		fmt.Printf("   Tool executions so far: %d\n", len(executions))
	case err != nil:
		panic(err)
	default:
		fmt.Printf("Agent answered without approval: %s\n", res.Content)
	}

	// 2. Inspect persisted snapshot in SQLite WAL
	if savedSnapshotID != "" {
		fmt.Println("2. Inspecting the persisted snapshot")
		snap := must(persistence.Snapshot(savedSnapshotID))
		payload := object(*snap.Payload)
		fmt.Printf("   Trace recorded: %t\n", payload["trace_id"] != nil && payload["trace_id"] != "")
		fmt.Printf("   Status: %v\n", payload["status"])
		fmt.Printf("   Revision: %d\n", *snap.Revision)

		// 3. Re-run with the exact action a human approved
		fmt.Println("3. Re-running with the approved action")
		res := must(agent.RunWith(prompt, types.AgentRunRequest{ApprovedActions: []types.ToolInvocation{*savedAction}}))
		fmt.Printf("   Final Assistant Response: %s\n", res.Content)
		fmt.Printf("   Tool executions: %d\n", len(executions))
	}
}
