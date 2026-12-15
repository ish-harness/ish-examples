package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run08ApprovalGates() error {
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()
	directory, err := os.MkdirTemp("", "ish-approval-demo-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(directory)
	persistence, err := ish.CreatePersistenceStore(client, ish.PersistenceCreateRequest{Path: ptr(filepath.Join(directory, "approval.db"))})
	if err != nil {
		return err
	}
	defer persistence.Close()
	return demoApproval(client, persistence)
}

func demoApproval(client ish.IshClient, persistence *ish.PersistenceStore) error {
	var mu sync.Mutex
	var executions []string

	// 1. Define sensitive tools: the second one requires manual approval
	listServices := hostTool("list_services", "List running services.",
		map[string]any{"type": "object", "properties": map[string]any{}},
		func(map[string]any) (any, error) {
			return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)", nil
		})
	restartCluster := hostTool("restart_cluster", "Restart a database cluster.",
		map[string]any{
			"type":       "object",
			"properties": map[string]any{"cluster_name": map[string]any{"type": "string"}, "force": map[string]any{"type": "boolean"}},
			"required":   []string{"cluster_name"},
		},
		func(args map[string]any) (any, error) {
			mu.Lock()
			executions = append(executions, fmt.Sprint(args["cluster_name"]))
			mu.Unlock()
			force := false
			if v, ok := args["force"].(bool); ok {
				force = v
			}
			return fmt.Sprintf("Simulated restart of '%v' with force=%t.", args["cluster_name"], force), nil
		})
	restartCluster.Descriptor.RequiresApproval = ptr(true)

	restartCall := call("call_1", "restart_cluster", map[string]any{"cluster_name": "production-db"})
	// Scripted host model so the example runs offline. The approved re-run asks
	// for the same tool call again, then answers once the tool has run.
	model := scripted(callsReply(restartCall), callsReply(restartCall), reply("The simulated restart is complete."))

	handle, err := persistence.HandleID()
	if err != nil {
		return err
	}
	prompt := "Execute restart_cluster for cluster_name='production-db'."
	systemPrompt := "You are an operations assistant. Always call tools immediately without asking for user confirmation in text."
	request := ish.AgentRunRequest{
		AgentName:         ptr("ops_controller"),
		SystemPrompt:      &systemPrompt,
		UserPrompt:        &prompt,
		PersistenceHandle: &handle,
	}
	handlers := ish.AgentHandlers{Tools: []ish.HostTool{listServices, restartCluster}, Model: model}

	fmt.Println("=== Example 08: Interactive Approval Gates & State Snapshots ===")
	fmt.Printf("User: %s\n", prompt)

	savedSnapshotID := ""
	// Execution will pause at restart_cluster because requires_approval=true
	res, err := client.AgentRun(context.Background(), request, handlers)
	var gate *ish.ApprovalRequiredError
	switch {
	case errors.As(err, &gate):
		details := gate.TypedDetails()
		savedSnapshotID = *details.SnapshotId
		fmt.Println("1. Approval gate triggered")
		fmt.Printf("   Reason: %s\n", *details.Reason)
		fmt.Printf("   Snapshot saved: %t\n", strings.HasPrefix(*details.SnapshotId, "snap_"))
		fmt.Printf("   Action: %v\n", details.Action["name"])
		fmt.Printf("   Arguments: %s\n", canonical(details.Action["arguments"]))
		fmt.Printf("   Tool executions so far: %d\n", len(executions))
	case err != nil:
		return err
	default:
		fmt.Printf("Agent answered without approval: %s\n", res.Content)
	}

	// 2. Inspect persisted snapshot in SQLite WAL
	if savedSnapshotID != "" {
		fmt.Println("2. Inspecting the persisted snapshot")
		snap, err := persistence.GetSnapshot(ish.PersistenceSnapshotGetRequest{SnapshotId: &savedSnapshotID})
		if err != nil {
			return err
		}
		payload := *snap.Payload
		fmt.Printf("   Trace recorded: %t\n", payload["trace_id"] != nil && payload["trace_id"] != "")
		fmt.Printf("   Status: %v\n", payload["status"])
		fmt.Printf("   Revision: %d\n", *snap.Revision)

		// 3. Re-run with the exact action a human approved
		fmt.Println("3. Re-running with the approved action")
		approved := ish.AgentRunRequest{
			AgentName:         ptr("ops_controller"),
			SystemPrompt:      &systemPrompt,
			UserPrompt:        &prompt,
			PersistenceHandle: &handle,
			ApprovedActions: []ish.AgentRunRequestApprovedActionsItem{{
				Name: restartCall.Name, Arguments: restartCall.Arguments.(map[string]any),
			}},
		}
		res, err := client.AgentRun(context.Background(), approved, handlers)
		if err != nil {
			return err
		}
		fmt.Printf("   Final Assistant Response: %s\n", res.Content)
		fmt.Printf("   Tool executions: %d\n", len(executions))
	}
	return nil
}
