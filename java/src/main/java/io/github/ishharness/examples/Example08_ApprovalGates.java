package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.IshClient;
import io.github.ishharness.WorkflowStepApprovalRequiredException;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;

public final class Example08_ApprovalGates {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library);
             DurableWorkflow workflow = new DurableWorkflow(ish, "wf-deploy-java")) {
            System.out.println("=== [08] ISH Java Durable Approval Gates & Resumption ===");
            JsonNode input = MAPPER.readTree("{\"target\":\"cluster-us-east\"}");

            String snapshotId = null;
            try {
                workflow.runHostStepSync("deploy", input, node -> node,
                        new DurableWorkflow.HostStepOptions(0, null, true, 0, 0.5, 2.0));
            } catch (Exception rawEx) {
                Throwable cause = rawEx instanceof CompletionException ? rawEx.getCause() : rawEx;
                if (cause instanceof WorkflowStepApprovalRequiredException ex) {
                    snapshotId = ex.snapshotId();
                    System.out.println("Caught approval gate: Step '" + ex.stepName() + "', Snapshot '" + snapshotId + "'");
                } else {
                    throw rawEx;
                }
            }

            if (snapshotId != null) {
                workflow.approve(snapshotId);
                System.out.println("Approval successfully recorded in native durability store.");

                workflow.runHostStepSync("deploy", input, node -> node,
                        new DurableWorkflow.HostStepOptions(0, null, true, 0, 0.5, 2.0));
                System.out.println("Step resumed after approval successfully!");
            }
        }
    }
}
