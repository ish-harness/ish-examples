package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ApprovalRequiredException;
import io.github.ishharness.HostModelProvider;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceCreateRequest;
import io.github.ishharness.PersistenceSnapshotGetRequest;
import io.github.ishharness.PersistenceSnapshotGetResponse;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.ToolCall;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public final class Example08_ApprovalGates {
    public static void main(String[] args) throws Exception {
        AtomicInteger executions = new AtomicInteger();

        // 1. Define sensitive tools that require manual approval
        IshClient.Tool listServices = tool("list_services", "List running services.",
            "{\"type\":\"object\",\"properties\":{}}",
            arguments -> "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)");
        IshClient.Tool restartCluster = tool("restart_cluster", "Restart a database cluster.",
            "{\"type\":\"object\",\"properties\":{\"cluster_name\":{\"type\":\"string\"},\"force\":{\"type\":\"boolean\"}},\"required\":[\"cluster_name\"]}",
            arguments -> {
                executions.incrementAndGet();
                String force = arguments.path("force").asBoolean(false) ? "True" : "False";
                return "Simulated restart of '" + arguments.get("cluster_name").asText() + "' with force=" + force + ".";
            }).requiresApproval(true);

        Map<String, Object> restartArguments = Map.of("cluster_name", "production-db");
        ToolCall restartCall = call("call_1", "restart_cluster", restartArguments);

        Path directory = Files.createTempDirectory("ish-approval-demo-");
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString());
             PersistenceStore persistence = new PersistenceStore(ish, PersistenceCreateRequest.builder().path(directory.resolve("approval.db").toString()).build())) {
            // Scripted host model so the example runs offline. The approved re-run asks
            // for the same tool call again, then answers once the tool has run.
            HostModelProvider model = scripted(
                calls(restartCall),
                calls(restartCall),
                reply("The simulated restart is complete."));
            Function<List<JsonNode>, IshClient.AgentRequest> buildRequest = approvedActions -> {
                IshClient.AgentRequest request = new IshClient.AgentRequest(AgentRunRequest.builder().agentName("ops_controller")
                    .instructions("You are an operations assistant. Always call tools immediately without asking for user confirmation in text.").build())
                    .modelProvider(model)
                    .tools(List.of(listServices, restartCluster))
                    .persistenceHandle(persistence.handle());
                return approvedActions == null ? request : request.approvedActions(approvedActions);
            };
            Agent agent = new Agent(ish, buildRequest.apply(null));

            System.out.println("=== Example 08: Interactive Approval Gates & State Snapshots ===");
            String prompt = "Execute restart_cluster for cluster_name='production-db'.";
            System.out.println("User: " + prompt);

            String savedSnapshotId = null;
            try {
                // Execution will pause at restart_cluster because requires_approval is set
                JsonNode res = agent.run(prompt);
                System.out.println("Agent answered without approval: " + res.get("content").asText());
            } catch (ApprovalRequiredException gate) {
                savedSnapshotId = gate.snapshotId();
                System.out.println("1. Approval gate triggered");
                System.out.println("   Reason: " + gate.reason());
                System.out.println("   Snapshot saved: " + gate.snapshotId().startsWith("snap_"));
                System.out.println("   Action: " + gate.action().get("name").asText());
                System.out.println("   Arguments: " + canonical(gate.action().get("arguments")));
                System.out.println("   Tool executions so far: " + executions.get());
            }

            // 2. Inspect persisted snapshot in SQLite WAL
            if (savedSnapshotId != null) {
                System.out.println("2. Inspecting the persisted snapshot");
                PersistenceSnapshotGetResponse snap = persistence.getSnapshot(PersistenceSnapshotGetRequest.builder().snapshotId(savedSnapshotId).build());
                if (snap.payload() != null) {
                    Object trace = snap.payload().get("trace_id");
                    System.out.println("   Trace recorded: " + (trace != null && !trace.toString().isEmpty()));
                    System.out.println("   Status: " + snap.payload().get("status"));
                    System.out.println("   Revision: " + snap.revision());
                }

                // 3. Re-run with the exact action a human approved
                System.out.println("3. Re-running with the approved action");
                JsonNode approved = MAPPER.valueToTree(Map.of("name", "restart_cluster", "arguments", restartArguments));
                JsonNode res = new Agent(ish, buildRequest.apply(List.of(approved))).run(prompt);
                System.out.println("   Final Assistant Response: " + res.get("content").asText());
                System.out.println("   Tool executions: " + executions.get());
            }
        } finally {
            try (var walk = Files.walk(directory)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
