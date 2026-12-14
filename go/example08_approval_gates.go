package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run08ApprovalGates() error {
	executions := 0

	// 1. Define sensitive tools that require manual approval
	listServices := tool("list_services", "List running services.",
		map[string]any{"type": "object", "properties": map[string]any{}},
		func(map[string]any) (any, error) {
			return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)", nil
		})
	restartCluster := tool("restart_cluster", "Restart a database cluster.",
		map[string]any{
			"type":       "object",
			"properties": map[string]any{"cluster_name": map[string]any{"type": "string"}, "force": map[string]any{"type": "boolean"}},
			"required":   []string{"cluster_name"},
		},
		func(args map[string]any) (any, error) {
			executions++
			force := "False"
			if v, _ := args["force"].(bool); v {
				force = "True"
			}
			return fmt.Sprintf("Simulated restart of '%v' with force=%s.", args["cluster_name"], force), nil
		})
	restartCluster.RequiresApproval = ptr(true)

	restartArguments := map[string]any{"cluster_name": "production-db"}
	restartCall := call("call_1", "restart_cluster", restartArguments)

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()
	directory, err := os.MkdirTemp("", "ish-approval-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	dbPath := filepath.Join(directory, "approval.db")
	persistence, err := ish.NewPersistenceStore(client, ish.PersistenceCreateRequest{Path: &dbPath})
	if err != nil {
		return err
	}
	defer persistence.Close()

	// Scripted host model so the example runs offline. The approved re-run asks
	// for the same tool call again, then answers once the tool has run.
	request := ish.AgentRequest{
		AgentName: ptr("ops_controller"),
		ModelProvider: scripted(
			callsReply(restartCall),
			callsReply(restartCall),
			reply("The simulated restart is complete."),
		),
		Instructions:      ptr("You are an operations assistant. Always call tools immediately without asking for user confirmation in text."),
		Tools:             []ish.Tool{listServices, restartCluster},
		PersistenceHandle: &persistence.Handle,
	}
	agent := ish.NewAgent(client, request)

	fmt.Println("=== Example 08: Interactive Approval Gates & State Snapshots ===")
	prompt := "Execute restart_cluster for cluster_name='production-db'."
	fmt.Printf("User: %s\n", prompt)

	savedSnapshotID := ""
	// Execution will pause at restart_cluster because requires_approval is set
	res, err := agent.Run(context.Background(), prompt)
	var gate *ish.ApprovalRequiredError
	switch {
	case errors.As(err, &gate):
		savedSnapshotID = gate.SnapshotID
		fmt.Println("1. Approval gate triggered")
		fmt.Printf("   Reason: %s\n", gate.Reason)
		fmt.Printf("   Snapshot saved: %t\n", strings.HasPrefix(gate.SnapshotID, "snap_"))
		fmt.Printf("   Action: %v\n", gate.Action["name"])
		fmt.Printf("   Arguments: %s\n", canonical(gate.Action["arguments"]))
		fmt.Printf("   Tool executions so far: %d\n", executions)
	case err != nil:
		return err
	default:
		fmt.Printf("Agent answered without approval: %s\n", res.Content)
	}

	// 2. Inspect persisted snapshot in SQLite WAL
	if savedSnapshotID != "" {
		fmt.Println("2. Inspecting the persisted snapshot")
		snap, err := persistence.GetSnapshot(ish.PersistenceSnapshotGetRequest{SnapshotId: savedSnapshotID})
		if err != nil {
			return err
		}
		if snap != nil {
			fmt.Printf("   Trace recorded: %t\n", snap.Payload["trace_id"] != nil && snap.Payload["trace_id"] != "")
			fmt.Printf("   Status: %v\n", snap.Payload["status"])
			fmt.Printf("   Revision: %d\n", *snap.Revision)
		}

		// 3. Re-run with the exact action a human approved
		fmt.Println("3. Re-running with the approved action")
		request.ApprovedActions = []ish.AgentRunRequestApprovedActionsItem{{Name: "restart_cluster", Arguments: restartArguments}}
		res, err := ish.NewAgent(client, request).Run(context.Background(), prompt)
		if err != nil {
			return err
		}
		fmt.Printf("   Final Assistant Response: %s\n", res.Content)
		fmt.Printf("   Tool executions: %d\n", executions)
	}
	return nil
}
