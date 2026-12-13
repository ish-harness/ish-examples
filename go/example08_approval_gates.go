package main

import (
	"context"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run08ApprovalGates() error {
	fmt.Println("=== Example 08: Interactive Approval Gates ===")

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

	input := map[string]any{"service": "billing", "version": "1.2.3"}
	req := ish.WorkflowCallbackStepRunRequest{
		Handle:           store.Handle,
		WorkflowId:       "wf-deploy-go",
		StepName:         "deploy",
		StepKey:          "deploy-prod-1",
		Input:            input,
		RequiresApproval: new(true),
	}
	deployFn := ish.ExecutorFunc(func(_ context.Context, _ any) (any, error) {
		return map[string]any{"deployed": true, "version": "1.2.3"}, nil
	})

	pending, err := client.WorkflowCallbackStepRunHandler(context.Background(), req, deployFn)
	if err != nil {
		return err
	}
	if pending.Status != "pending_approval" || pending.SnapshotId == nil {
		return fmt.Errorf("expected pending_approval, got %+v", pending)
	}
	snapshotID := *pending.SnapshotId
	fmt.Printf("Paused at step '%s' awaiting approval (snapshot: %s)\n", req.StepName, snapshotID)

	if _, err := client.WorkflowApprove(ish.WorkflowApproveRequest{Handle: store.Handle, SnapshotId: snapshotID}); err != nil {
		return err
	}
	fmt.Printf("Approved snapshot %s. Resuming workflow...\n", snapshotID)

	res, err := client.WorkflowCallbackStepRunHandler(context.Background(), req, deployFn)
	if err != nil {
		return err
	}
	fmt.Printf("Resumed output (status %s): %v\n", res.Status, res.Output)
	return nil
}
