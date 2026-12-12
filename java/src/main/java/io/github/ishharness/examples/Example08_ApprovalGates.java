package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.Ops;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.WorkflowApproveRequest;
import io.github.ishharness.WorkflowCallbackStepRunRequest;
import io.github.ishharness.WorkflowCallbackStepRunResponse;
import io.github.ishharness.WorkflowStepCancellationToken;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Example08_ApprovalGates {
    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library);
             PersistenceStore store = new PersistenceStore(ish.ops())) {
            System.out.println("=== [08] ISH Java Durable Approval Gates & Resumption ===");
            Ops ops = ish.ops();
            var step = WorkflowCallbackStepRunRequest.builder()
                    .handle(store.handle()).workflowId("wf-deploy-java").stepName("deploy").stepKey("deploy")
                    .input(Map.of("target", "cluster-us-east"))
                    .position(0L).requiresApproval(true).retries(0L).backoffSeconds(0.5).backoffFactor(2.0)
                    .build();

            WorkflowCallbackStepRunResponse pending = runDeploy(ish, step);
            if ("pending_approval".equals(pending.status())) {
                String snapshotId = pending.snapshotId();
                System.out.println("Caught approval gate: Step 'deploy', Snapshot '" + snapshotId + "'");
                ops.workflowApprove(WorkflowApproveRequest.builder().handle(store.handle()).snapshotId(snapshotId).build());
                System.out.println("Approval successfully recorded in native durability store.");

                runDeploy(ish, step);
                System.out.println("Step resumed after approval successfully!");
            }
        }
    }

    private static WorkflowCallbackStepRunResponse runDeploy(IshClient ish, WorkflowCallbackStepRunRequest step) {
        return ish.runWorkflowStepAsync(step, (input, cancel) -> CompletableFuture.completedFuture(input),
                new WorkflowStepCancellationToken()).toCompletableFuture().join();
    }
}
