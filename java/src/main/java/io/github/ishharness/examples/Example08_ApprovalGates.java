package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.IshClient;
import java.nio.file.Path;

public final class Example08_ApprovalGates {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library);
             DurableWorkflow workflow = new DurableWorkflow(ish, "wf-deploy-java")) {
            System.out.println("=== [08] ISH Java Durable Approval Gates & Resumption ===");
            JsonNode input = MAPPER.readTree("{\"target\":\"cluster-us-east\"}");

            JsonNode pending = workflow.runHostStepSync("deploy", input, node -> node,
                    new DurableWorkflow.HostStepOptions(0, null, true, 0, 0.5, 2.0));
            if (pending.path("status").asText().equals("pending_approval")) {
                String snapshotId = pending.path("snapshot_id").asText();
                System.out.println("Caught approval gate: Step 'deploy', Snapshot '" + snapshotId + "'");
                workflow.approve(snapshotId);
                System.out.println("Approval successfully recorded in native durability store.");

                workflow.runHostStepSync("deploy", input, node -> node,
                        new DurableWorkflow.HostStepOptions(0, null, true, 0, 0.5, 2.0));
                System.out.println("Step resumed after approval successfully!");
            }
        }
    }
}
