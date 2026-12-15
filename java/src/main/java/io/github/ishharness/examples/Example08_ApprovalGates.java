package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.AgentRunRequestApprovedActionsItem;
import io.github.ishharness.ApprovalRequiredException;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.HostTool;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceCreateRequest;
import io.github.ishharness.PersistenceSnapshotGetRequest;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.ToolCall;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Example 08: Interactive Approval Gates &amp; State Snapshot Resumption.
 *
 * <ul>
 *   <li>Guarding destructive actions with a host tool descriptor that sets requires_approval=true
 *   <li>Intercepting execution with ApprovalRequiredException
 *   <li>Inspecting the persisted state snapshot in SQLite WAL
 *   <li>Re-running with the approved action set as the request's approved_actions
 * </ul>
 */
public final class Example08_ApprovalGates {
    private static final List<String> EXECUTIONS = new ArrayList<>();

    // 1. Define sensitive tools: the second one requires manual approval
    private static final List<HostTool> TOOLS = List.of(
        new HostTool(
            new ToolDescriptor()
                .withName("list_services")
                .withDescription("List running services.")
                .withParameters(object("{\"type\": \"object\", \"properties\": {}}")),
            ToolHandler.blocking((name, arguments, cancel) ->
                text("Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)"))),
        new HostTool(
            new ToolDescriptor()
                .withName("restart_cluster")
                .withDescription("Restart a database cluster.")
                .withParameters(object("""
                    {"type": "object",
                     "properties": {"cluster_name": {"type": "string"}, "force": {"type": "boolean"}},
                     "required": ["cluster_name"]}"""))
                .withRequiresApproval(true),
            ToolHandler.blocking((name, arguments, cancel) -> {
                EXECUTIONS.add(arguments.get("cluster_name").asText());
                return text("Simulated restart of '" + arguments.get("cluster_name").asText()
                    + "' with force=" + arguments.path("force").asBoolean(false) + ".");
            })));

    private static final Map<String, JsonNode> RESTART_ARGUMENTS = Map.of("cluster_name", text("production-db"));
    private static final ToolCall RESTART_CALL = call("restart_cluster", RESTART_ARGUMENTS);

    private static void demoApproval(IshClient client, PersistenceStore persistence) {
        // Scripted host model so the example runs offline. The approved re-run asks
        // for the same tool call again, then answers once the tool has run.
        var model = scripted(
            calls(RESTART_CALL),
            calls(RESTART_CALL),
            reply("The simulated restart is complete."));

        String prompt = "Execute restart_cluster for cluster_name='production-db'.";
        AgentRunRequest request = new AgentRunRequest()
            .withAgentName("ops_controller")
            .withSystemPrompt("You are an operations assistant. Always call tools immediately without asking for user confirmation in text.")
            .withUserPrompt(prompt)
            .withPersistenceHandle(persistence.handleId());
        AgentHandlers handlers = new AgentHandlers().withTools(TOOLS).withModel(model);

        System.out.println("=== Example 08: Interactive Approval Gates & State Snapshots ===");
        System.out.println("User: " + prompt);

        String savedSnapshotId = null;

        try {
            // Execution will pause at restart_cluster because requires_approval=true
            var res = client.agentRun(request, handlers, null);
            System.out.println("Agent answered without approval: " + res.content());
        } catch (ApprovalRequiredException gate) {
            var details = gate.typedDetails();
            savedSnapshotId = details.snapshotId().orElseThrow();
            System.out.println("1. Approval gate triggered");
            System.out.println("   Reason: " + details.reason().orElseThrow());
            System.out.println("   Snapshot saved: " + savedSnapshotId.startsWith("snap_"));
            System.out.println("   Action: " + details.action().orElseThrow().get("name").asText());
            System.out.println("   Arguments: " + canonical(details.action().orElseThrow().get("arguments")));
            System.out.println("   Tool executions so far: " + EXECUTIONS.size());
        }

        // 2. Inspect persisted snapshot in SQLite WAL
        if (savedSnapshotId != null) {
            System.out.println("2. Inspecting the persisted snapshot");
            var snap = persistence.getSnapshot(new PersistenceSnapshotGetRequest().withSnapshotId(savedSnapshotId));
            var payload = snap.payload().orElseThrow();
            System.out.println("   Trace recorded: " + !payload.get("trace_id").asText("").isEmpty());
            System.out.println("   Status: " + payload.get("status").asText());
            System.out.println("   Revision: " + snap.revision().orElseThrow());

            // 3. Re-run with the exact action a human approved
            System.out.println("3. Re-running with the approved action");
            AgentRunRequest approved = new AgentRunRequest()
                .withAgentName("ops_controller")
                .withSystemPrompt(request.systemPrompt().orElseThrow())
                .withUserPrompt(prompt)
                .withPersistenceHandle(persistence.handleId())
                .withApprovedActions(List.of(new AgentRunRequestApprovedActionsItem()
                    .withName(RESTART_CALL.name().orElseThrow())
                    .withArguments(RESTART_ARGUMENTS)));
            var res = client.agentRun(approved, handlers, null);
            System.out.println("   Final Assistant Response: " + res.content());
            System.out.println("   Tool executions: " + EXECUTIONS.size());
        }
    }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("ish-approval-demo-");
        try (IshClient client = IshClient.open(new ClientOptions());
             PersistenceStore persistence = PersistenceStore.create(client,
                 new PersistenceCreateRequest().withPath(directory.resolve("approval.db").toString()))) {
            demoApproval(client, persistence);
        } finally {
            deleteTree(directory);
        }
    }
}
