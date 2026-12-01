/**
 * Example 08: Interactive Approval Gates & Resumption in TypeScript
 *
 * Demonstrates:
 * 1. Guarding sensitive/destructive workflow operations with requiresApproval
 * 2. Catching WorkflowStepApprovalRequiredError with snapshotId
 * 3. Inspecting checkpointed state
 * 4. Approving and resuming execution with fixed stepKey / position
 */

import { IshClient, DurableWorkflow, WorkflowStepApprovalRequiredError } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Approval Gates & Resumption ===");

  const ish = new IshClient();
  try {
    const workflow = new DurableWorkflow(ish, "wf-deploy-prod-42");

    // Step 1: Normal automated step
    console.log("1. Executing automated step: 'verify_build'");
    const buildStep = await workflow.runHostStep(
      "verify_build",
      { commit: "7f90abcd" },
      (input) => ({ status: "SUCCESS", artifact: `sha256:${input.commit}` }),
      { position: 0 }
    );
    console.log("   Result:", buildStep);

    // Step 2: Destructive / Sensitive step requiring approval
    console.log("\n2. Executing gate-protected step: 'deploy_to_production' (requires approval)...");
    let caughtSnapshotId = "";
    try {
      await workflow.runHostStep(
        "deploy_to_production",
        { env: "production", target: "prod-cluster-us-east" },
        (input) => ({ deployed: true, target: input.target }),
        { position: 1, requiresApproval: true }
      );
      console.log("Unexpected: Step executed without approval.");
    } catch (err) {
      if (err instanceof WorkflowStepApprovalRequiredError) {
        console.log(`   [GATE BLOCKED] Approval Required!`);
        console.log(`   Step: ${err.stepName}, Snapshot: ${err.snapshotId}`);
        caughtSnapshotId = err.snapshotId;
      } else {
        throw err;
      }
    }

    // Step 3: Human Reviewer grants approval
    if (caughtSnapshotId) {
      console.log(`\n3. Operator grants approval for snapshot '${caughtSnapshotId}':`);
      workflow.approve(caughtSnapshotId);
      console.log("   Approval recorded successfully in Rust durability engine.");

      // Step 4: Re-running step with position 1 now succeeds
      console.log("\n4. Resuming workflow step with approval in place:");
      const finalStep = await workflow.runHostStep(
        "deploy_to_production",
        { env: "production", target: "prod-cluster-us-east" },
        (input) => ({ deployed: true, target: input.target }),
        { position: 1, requiresApproval: true }
      );
      console.log("   Execution output:", finalStep);
    }

    workflow.close();
    console.log("\nApproval Gate workflow verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch(console.error);
