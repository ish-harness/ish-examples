package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.*;
import io.github.ishharness.errors.ApprovalRequiredError;
import io.github.ishharness.types.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Example 08: Interactive Approval Gates &amp; State Snapshot Resumption.
 *
 * <ul>
 *   <li>Guarding destructive actions with a tool that sets requires_approval=true
 *   <li>Intercepting execution with ApprovalRequiredError
 *   <li>Inspecting the persisted state snapshot in SQLite WAL
 *   <li>Re-running with the approved action set as the run's approved_actions
 * </ul>
 */
public final class Example08_ApprovalGates {
    private static final List<String> EXECUTIONS = new ArrayList<>();

    static Object listServices(ObjectNode arguments, Cancellation cancellation) {
        return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)";
    }

    static Object restartCluster(ObjectNode arguments, Cancellation cancellation) {
        EXECUTIONS.add(arguments.get("cluster_name").asText());
        return "Simulated restart of '" + arguments.get("cluster_name").asText()
            + "' with force=" + arguments.path("force").asBoolean(false) + ".";
    }

    // 1. Define sensitive tools: the second one requires manual approval
    private static final List<Tool> TOOLS = List.of(
        new Tool("list_services", "List running services.", "", Example08_ApprovalGates::listServices),
        new Tool("restart_cluster", "Restart a database cluster.", "cluster_name: string, force: boolean?",
            Example08_ApprovalGates::restartCluster).withRequiresApproval(true));

    private static final ToolCall RESTART_CALL = call("call_1", "restart_cluster", Map.of("cluster_name", "production-db"));

    private static void demoApproval(Persistence persistence) {
        // Scripted host model so the example runs offline. The approved re-run asks
        // for the same tool call again, then answers once the tool has run.
        var model = scripted(
            calls(RESTART_CALL),
            calls(RESTART_CALL),
            reply("The simulated restart is complete."));

        String prompt = "Execute restart_cluster for cluster_name='production-db'.";
        var agent = new Agent()
            .withName("ops_controller")
            .withInstructions("You are an operations assistant. Always call tools immediately without asking for user confirmation in text.")
            .withTools(TOOLS)
            .withPersistence(persistence)
            .withModelHandler(model::answer);

        System.out.println("=== Example 08: Interactive Approval Gates & State Snapshots ===");
        System.out.println("User: " + prompt);

        String savedSnapshotId = null;
        ToolInvocation savedAction = null;

        try {
            // Execution will pause at restart_cluster because requires_approval=true
            var res = agent.run(prompt);
            System.out.println("Agent answered without approval: " + res.getContent());
        } catch (ApprovalRequiredError gate) {
            var details = gate.getDetails();
            if (details == null || details.getSnapshotId() == null || details.getAction() == null) {
                throw gate;
            }
            savedSnapshotId = details.getSnapshotId();
            savedAction = details.getAction();
            System.out.println("1. Approval gate triggered");
            System.out.println("   Reason: " + details.getReason());
            System.out.println("   Snapshot saved: " + savedSnapshotId.startsWith("snap_"));
            System.out.println("   Action: " + details.getAction().getName());
            System.out.println("   Arguments: " + canonical(details.getAction().getArguments()));
            System.out.println("   Tool executions so far: " + EXECUTIONS.size());
        }

        // 2. Inspect persisted snapshot in SQLite WAL
        if (savedSnapshotId != null) {
            System.out.println("2. Inspecting the persisted snapshot");
            var snap = persistence.snapshot(savedSnapshotId);
            JsonNode payload = node(snap.getPayload());
            System.out.println("   Trace recorded: " + !payload.get("trace_id").asText("").isEmpty());
            System.out.println("   Status: " + payload.get("status").asText());
            System.out.println("   Revision: " + snap.getRevision());

            // 3. Re-run the same agent with the exact action a human approved
            System.out.println("3. Re-running with the approved action");
            var res = agent.run(prompt, new AgentRunRequest().withApprovedActions(List.of(savedAction)));
            System.out.println("   Final Assistant Response: " + res.getContent());
            System.out.println("   Tool executions: " + EXECUTIONS.size());
        }
    }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("ish-approval-demo-");
        try (Persistence persistence = new Persistence(new PersistenceOptions().withPath(directory.resolve("approval.db").toString()))) {
            demoApproval(persistence);
        } finally {
            deleteTree(directory);
        }
    }
}
