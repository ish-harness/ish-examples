package main

import (
	"context"
	"errors"
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run08ApprovalGates() error {
	fmt.Println("=== Example 08: Interactive Approval Gates ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	wf, err := ish.NewDurableWorkflow(client, "wf-deploy-go", "")
	if err != nil {
		return err
	}
	defer wf.Close()

	opts := ish.HostDurableStepOptions{
		StepKey:          "deploy-prod-1",
		RequiresApproval: true,
	}
	input := map[string]any{"service": "billing", "version": "1.2.3"}
	deployFn := func(_ context.Context, _ any) (any, error) {
		return map[string]any{"deployed": true, "version": "1.2.3"}, nil
	}

	_, err = wf.RunHostStep(context.Background(), "deploy", input, deployFn, opts)
	var approvalErr *ish.WorkflowStepApprovalRequiredError
	if !errors.As(err, &approvalErr) {
		return fmt.Errorf("expected WorkflowStepApprovalRequiredError, got %v", err)
	}
	fmt.Printf("Paused at step '%s' awaiting approval (snapshot: %s)\n", approvalErr.StepName, approvalErr.SnapshotID)

	if err := wf.Approve(approvalErr.SnapshotID); err != nil {
		return err
	}
	fmt.Printf("Approved snapshot %s. Resuming workflow...\n", approvalErr.SnapshotID)

	out, err := wf.RunHostStep(context.Background(), "deploy", input, deployFn, opts)
	if err != nil {
		return err
	}
	fmt.Printf("Resumed output: %v\n", out)
	return nil
}
