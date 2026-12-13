package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ishharness.Condition;
import io.github.ishharness.ConditionalBranch;
import io.github.ishharness.ConditionalEdges;
import io.github.ishharness.StorageConnector;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceOpenConnectorRequest;
import io.github.ishharness.PersistenceOpenConnectorRequestMode;
import io.github.ishharness.PersistenceOpenConnectorRequestOverflowPolicy;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.PersistenceWorkflowStepsRequest;
import io.github.ishharness.StateReducer;
import io.github.ishharness.StepHandler;
import io.github.ishharness.WorkflowGraph;
import io.github.ishharness.WorkflowGraphBuilder;
import io.github.ishharness.GraphNode;
import io.github.ishharness.GraphNodeKind;
import io.github.ishharness.WorkflowGraphRunRequest;
import io.github.ishharness.WorkflowGraphRunResponse;
import io.github.ishharness.WorkflowRunStepRequest;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.nio.file.Path;

public final class Example02_Workflows {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString());
             PersistenceStore store = new PersistenceStore(ish)) {
            System.out.println("=== [02] ISH Java Durable Workflows & Checkpoint Replay ===");
            IshClient ops = ish;
            String workflowId = "wf-data-pipeline-java";
            var step1 = ops.workflowRunStep(WorkflowRunStepRequest.builder()
                    .handle(store.handle()).workflowId(workflowId).stepName("extract_data").operation("crypto.sha256")
                    .input(Map.of("text", "input data record batch 1")).position(0L)
                    .requiresApproval(false).retries(0L).backoffSeconds(0.5).backoffFactor(2.0).build());
            String hash1 = MAPPER.valueToTree(step1.output()).get("sha256").asText();
            System.out.println("Step 1 (extract_data) Hash: " + hash1);

            var step2 = ops.workflowRunStep(WorkflowRunStepRequest.builder()
                    .handle(store.handle()).workflowId(workflowId).stepName("transform_data").operation("crypto.sha256")
                    .input(Map.of("text", "transformed record batch 1")).position(1L)
                    .requiresApproval(false).retries(0L).backoffSeconds(0.5).backoffFactor(2.0).build());
            String hash2 = MAPPER.valueToTree(step2.output()).get("sha256").asText();
            System.out.println("Step 2 (transform_data) Hash: " + hash2);

            var steps = store.getWorkflowSteps(PersistenceWorkflowStepsRequest.builder().workflowId(workflowId).build()).steps();
            System.out.println("Workflow steps persisted in WAL: " + steps.size() + " completed steps.");

            runControlFlow(ops);
        }
    }

    private static void runControlFlow(IshClient ops) throws Exception {
        System.out.println("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
        try (PersistenceStore store = ops.openStorageConnector(PersistenceOpenConnectorRequest.builder()
                .mode(PersistenceOpenConnectorRequestMode.MEMORY).capacity(128L)
                .overflowPolicy(PersistenceOpenConnectorRequestOverflowPolicy.REJECT).build(), new MemoryConnector())) {
            WorkflowGraph graph = new WorkflowGraphBuilder().entry("start").maxSteps(24L)
                .addStep("start", "noop").addStep("left", "left").addStep("right", "right")
                .addNode(GraphNode.builder().id("join").handler("noop").kind(GraphNodeKind.STEP).join(true).build())
                .addNode(GraphNode.builder().id("map").handler("map_item").kind(GraphNodeKind.MAP_FAN_OUT).itemsPath("items").outputKey("mapped").maxConcurrency(2L).build())
                .addNode(GraphNode.builder().id("draft").handler("increment").kind(GraphNodeKind.STEP).maxVisits(4L).build())
                .addStep("verify", "noop").addParallelEdge("start", "left", "right")
                .addEdge("left", "join").addEdge("right", "join").addEdge("join", "map")
                .addEdge("map", "draft").addEdge("draft", "verify")
                .setConditionalEdge("verify", ConditionalEdges.builder()
                    .branches(List.of(ConditionalBranch.builder().when(Condition.lt("score", 1)).to("draft").build()))
                    .default_("END").build())
                .setReducer("ordered", StateReducer.APPEND).setReducer("sum", StateReducer.SUM)
                .build();
            List<String> calls = new CopyOnWriteArrayList<>();
            StepHandler handler = (name, state) -> {
                calls.add(name);
                return switch (name) {
                    case "left" -> Map.of("ordered", List.of("left"), "sum", 1);
                    case "right" -> Map.of("ordered", List.of("right"), "sum", 2);
                    case "map_item" -> state.path("item").deepCopy();
                    case "increment" -> Map.of("score", state.path("score").asDouble() + 0.5);
                    default -> Map.of();
                };
            };
            var request = WorkflowGraphRunRequest.builder().handle(store.handle()).graph(graph)
                .workflowId("wf-control-flow-example")
                .initialState(Map.of("items", List.of("a", "b", "c"), "score", 0)).build();
            WorkflowGraphRunResponse first = ops.workflowGraphRunHandlers(request, Map.of(), handler);
            int callsAfterFirst = calls.size();
            WorkflowGraphRunResponse replay = ops.workflowGraphRunHandlers(request, Map.of(), handler);
            JsonNode firstState = MAPPER.valueToTree(first.state());
            if (!firstState.equals(MAPPER.valueToTree(replay.state())) || calls.size() != callsAfterFirst)
                throw new IllegalStateException("workflow replay changed state or called steps again");
            System.out.println("Connector-backed run: " + firstState);
            System.out.println("Replay callback additions: " + (calls.size() - callsAfterFirst));
        }
    }

    private static final class MemoryConnector implements StorageConnector {
        private final Map<String, JsonNode> rows = new ConcurrentHashMap<>();
        private static String key(String collection, String key) { return collection + "/" + key; }
        public JsonNode get(String collection, String key) { JsonNode row = rows.get(key(collection, key)); return row == null ? null : row.deepCopy(); }
        public void put(String collection, String key, JsonNode record) { rows.put(key(collection, key), record.deepCopy()); }
        public synchronized boolean putIf(String collection, String key, JsonNode record, BigInteger expectedRevision) {
            String id = key(collection, key); JsonNode existing = rows.get(id);
            if (expectedRevision == null ? existing != null : existing == null || !new BigInteger(existing.path("revision").asText("-1")).equals(expectedRevision)) return false;
            rows.put(id, record.deepCopy()); return true;
        }
        // Rust now applies filters, ordering and limits to scan() results (no query pushdown).
        public List<JsonNode> scan(String collection) {
            List<JsonNode> found = new ArrayList<>();
            rows.forEach((id, row) -> { if (id.startsWith(collection + "/")) found.add(row.deepCopy()); });
            return found;
        }
        public boolean delete(String collection, String key) { return rows.remove(key(collection, key)) != null; }
    }
}
