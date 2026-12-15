package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.Cancellation;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.Condition;
import io.github.ishharness.ConditionCompare;
import io.github.ishharness.CompareOperator;
import io.github.ishharness.ConditionalBranch;
import io.github.ishharness.ConditionalEdges;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.DurableWorkflowOptions;
import io.github.ishharness.GraphNode;
import io.github.ishharness.NodeKind;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceCreateRequest;
import io.github.ishharness.PersistenceOpenConnectorRequest;
import io.github.ishharness.WalMode;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.StateReducer;
import io.github.ishharness.StorageDelete;
import io.github.ishharness.StorageGet;
import io.github.ishharness.StorageHandler;
import io.github.ishharness.StoragePut;
import io.github.ishharness.StoragePutIf;
import io.github.ishharness.StorageQuery;
import io.github.ishharness.StorageRecord;
import io.github.ishharness.StorageRequest;
import io.github.ishharness.ToolHandler;
import io.github.ishharness.WorkflowGraph;
import io.github.ishharness.WorkflowGraphAddConditionalRequest;
import io.github.ishharness.WorkflowGraphAddEdgeRequest;
import io.github.ishharness.WorkflowGraphAddNodeRequest;
import io.github.ishharness.GraphNode;
import io.github.ishharness.NodeKind;
import io.github.ishharness.WorkflowGraphAddParallelRequest;
import io.github.ishharness.WorkflowGraphBuildRequest;
import io.github.ishharness.WorkflowGraphBuilder;
import io.github.ishharness.WorkflowGraphCreateRequest;
import io.github.ishharness.WorkflowGraphRunRequest;
import io.github.ishharness.WorkflowGraphSetReducerRequest;
import io.github.ishharness.StateReducer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Example 02: Durable Workflows with Step Memoization and Retries.
 *
 * <ul>
 *   <li>Multi-step durable workflows built with WorkflowGraphBuilder and run by DurableWorkflow.runGraph
 *   <li>Automatic step memoization (completed steps are replayed from persistence)
 *   <li>Replay execution without re-running completed steps
 *   <li>Parallel branches, a bounded map step and a condition loop evaluated in Rust
 *   <li>A host storage connector that keeps the workflow records in memory
 * </ul>
 */
public final class Example02_Workflows {
    private static final Map<String, Integer> CALL_COUNT = new LinkedHashMap<>();

    static {
        CALL_COUNT.put("fetch_user", 0);
        CALL_COUNT.put("enrich_profile", 0);
        CALL_COUNT.put("generate_report", 0);
    }

    // Step handlers receive the step name and the workflow state and return the next state.
    private static ObjectNode copy(JsonNode state) {
        return ((ObjectNode) state).deepCopy();
    }

    private static JsonNode fetchUser(String name, JsonNode state) {
        CALL_COUNT.merge("fetch_user", 1, Integer::sum);
        return copy(state).put("name", "Ada Lovelace").put("role", "Mathematician");
    }

    private static JsonNode enrichProfile(String name, JsonNode state) {
        CALL_COUNT.merge("enrich_profile", 1, Integer::sum);
        ObjectNode next = copy(state);
        next.set("projects", node(List.of("Analytical Engine", "First Algorithm")));
        return next.put("verified", true);
    }

    private static JsonNode generateReport(String name, JsonNode state) {
        CALL_COUNT.merge("generate_report", 1, Integer::sum);
        List<String> projects = new ArrayList<>();
        state.get("projects").forEach(project -> projects.add(project.asText()));
        String report = "Report for " + state.get("name").asText() + " (" + state.get("role").asText() + "): verified="
            + state.get("verified").asBoolean() + ", projects=" + String.join(", ", projects);
        return copy(state).put("report", report);
    }

    /** Example host storage adapter; Rust retains WAL and workflow semantics. */
    private static final class MemoryConnector {
        private final Map<String, StorageRecord> rows = new LinkedHashMap<>();

        private static String rowKey(String collection, String key) {
            return collection + "\u0000" + key;
        }

        private static String collectionOf(String rowKey) {
            return rowKey.substring(0, rowKey.indexOf('\u0000'));
        }

        /** The record's members by name: its revision plus the members Rust does not model. */
        private static Map<String, JsonNode> fields(StorageRecord record) {
            Map<String, JsonNode> fields = new HashMap<>();
            if (record.getExtra() != null) fields.putAll(record.getExtra());
            if (record.getRevision() != null) fields.put("revision", node(record.getRevision()));
            return fields;
        }

        synchronized JsonNode handle(StorageRequest request, Cancellation cancel) {
            // Dispatch on the request type (its op is get, put, put_if, query or delete).
            switch (request) {
                case StorageGet r -> {
                    StorageRecord row = rows.get(rowKey(r.getCollection(), r.getKey()));
                    return row == null ? NullNode.instance : node(row);
                }
                case StoragePut r -> {
                    rows.put(rowKey(r.getCollection(), r.getKey()), r.getRecord());
                    return NullNode.instance;
                }
                case StoragePutIf r -> {
                    String id = rowKey(r.getCollection(), r.getKey());
                    StorageRecord current = rows.get(id);
                    Long revision = current == null ? null : current.getRevision();
                    if (!Objects.equals(revision, r.getExpectedRevision())) {
                        return node(false);
                    }
                    rows.put(id, r.getRecord());
                    return node(true);
                }
                case StorageQuery r -> {
                    List<StorageRecord> found = new ArrayList<>();
                    rows.forEach((id, row) -> {
                        Map<String, JsonNode> fields = fields(row);
                        if (collectionOf(id).equals(r.getCollection())
                            && r.getFilters().properties().stream().allMatch(f -> f.getValue().equals(fields.getOrDefault(f.getKey(), NullNode.instance)))) {
                            found.add(row);
                        }
                    });
                    if (r.getOrderBy() != null) {
                        String field = r.getOrderBy();
                        Comparator<StorageRecord> order = Comparator
                            .comparing((StorageRecord row) -> fields(row).get(field) == null || fields(row).get(field).isNull())
                            .thenComparing((a, b) -> compare(fields(a).get(field), fields(b).get(field)));
                        found.sort(Boolean.TRUE.equals(r.getDescending()) ? order.reversed() : order);
                    }
                    return node(r.getLimit() != null ? found.subList(0, (int) Math.min(found.size(), r.getLimit())) : found);
                }
                case StorageDelete r -> {
                    return node(rows.remove(rowKey(r.getCollection(), r.getKey())) != null);
                }
                default -> throw new IllegalArgumentException("unsupported storage request: " + request);
            }
        }

        private static int compare(JsonNode a, JsonNode b) {
            if (a == null || a.isNull() || b == null || b.isNull()) return 0;
            return a.isNumber() && b.isNumber() ? Double.compare(a.asDouble(), b.asDouble()) : a.asText().compareTo(b.asText());
        }
    }

    private static void addStep(WorkflowGraphBuilder builder, String nodeId, Boolean join, Long maxVisits) {
        builder.addNode(new WorkflowGraphAddNodeRequest().withNode(new GraphNode().withId(nodeId).withHandler(nodeId)
            .withKind(NodeKind.STEP).withJoin(join).withMaxVisits(maxVisits)));
    }

    private static void addEdge(WorkflowGraphBuilder builder, String source, String target) {
        builder.addEdge(new WorkflowGraphAddEdgeRequest().withFrom(source).withTo(target));
    }

    private static String counts() {
        List<String> parts = new ArrayList<>();
        CALL_COUNT.forEach((name, count) -> parts.add(name + "=" + count));
        return String.join(" ", parts);
    }

    private static void runOnboarding(IshClient client, Path directory) {
        // Rust runs the steps in order, feeding each output into the next step.
        WorkflowGraph graph;
        try (WorkflowGraphBuilder builder = WorkflowGraphBuilder.create(client, new WorkflowGraphCreateRequest().withEntry("fetch_user"))) {
            for (String step : List.of("fetch_user", "enrich_profile", "generate_report")) {
                addStep(builder, step, null, null);
            }
            addEdge(builder, "fetch_user", "enrich_profile");
            addEdge(builder, "enrich_profile", "generate_report");
            addEdge(builder, "generate_report", "END");
            graph = builder.build(new WorkflowGraphBuildRequest()).getGraph();
        }

        Map<String, ToolHandler> handlers = Map.of(
            "fetch_user", ToolHandler.blocking((name, state, cancel) -> fetchUser(name, state)),
            "enrich_profile", ToolHandler.blocking((name, state, cancel) -> enrichProfile(name, state)),
            "generate_report", ToolHandler.blocking((name, state, cancel) -> generateReport(name, state)));
        try (DurableWorkflow workflow = DurableWorkflow.create(client,
            new PersistenceCreateRequest().withPath(directory.resolve("workflow.db").toString()),
            new DurableWorkflowOptions().withWorkflowId("wf_onboarding_ada_001"))) {
            System.out.println("PART 1: Durable onboarding pipeline with step memoization");
            var request = new WorkflowGraphRunRequest().withGraph(graph).withInitialState(node(Map.of("user_id", "usr_ada")));
            var run1 = workflow.runGraph(request, handlers);
            System.out.println("Run 1 report: " + run1.getState().get("report").asText());
            System.out.println("Step invocations after run 1: " + counts());
            var run2 = workflow.runGraph(request, handlers);
            System.out.println("Run 2 report: " + run2.getState().get("report").asText());
            System.out.println("Step invocations after replay: " + counts());
        }
    }

    private static void runControlFlowExample(IshClient client) {
        System.out.println("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
        MemoryConnector connector = new MemoryConnector();
        List<String> calls = new CopyOnWriteArrayList<>();

        Map<String, ToolHandler> handlers = new HashMap<>();
        handlers.put("start", step(calls, "noop", state -> node(Map.of())));
        handlers.put("left", step(calls, "left", state -> node(Map.of("ordered", List.of("left"), "sum", 1))));
        handlers.put("right", step(calls, "right", state -> node(Map.of("ordered", List.of("right"), "sum", 2))));
        handlers.put("join", step(calls, "noop", state -> node(Map.of())));
        handlers.put("map", step(calls, "map_item", state -> state.get("item")));
        handlers.put("draft", step(calls, "increment", state -> node(Map.of("score", state.path("score").asDouble(0) + 0.5))));
        handlers.put("verify", step(calls, "noop", state -> node(Map.of())));

        WorkflowGraph graph;
        try (WorkflowGraphBuilder builder = WorkflowGraphBuilder.create(client,
            new WorkflowGraphCreateRequest().withEntry("start").withMaxSteps(24L))) {
            addStep(builder, "start", null, null);
            addStep(builder, "left", null, null);
            addStep(builder, "right", null, null);
            addStep(builder, "join", true, null);
            builder.addNode(new WorkflowGraphAddNodeRequest().withNode(new GraphNode().withId("map").withHandler("map")
                .withKind(NodeKind.MAP_FAN_OUT)
                .withItemsPath("items").withOutputKey("mapped").withMaxConcurrency(2L)));
            addStep(builder, "draft", null, 4L);
            addStep(builder, "verify", null, null);
            builder.addParallel(new WorkflowGraphAddParallelRequest().withFrom("start").withTargets(List.of("left", "right")));
            addEdge(builder, "left", "join");
            addEdge(builder, "right", "join");
            addEdge(builder, "join", "map");
            addEdge(builder, "map", "draft");
            addEdge(builder, "draft", "verify");
            builder.addConditional(new WorkflowGraphAddConditionalRequest()
                .withFrom("verify")
                .withBranches(List.of(new ConditionalBranch()
                    .withWhen(new ConditionCompare().withOp(CompareOperator.LT).withPath("score").withValue(node(1.0)))
                    .withTo("draft")))
                .withDefault_("END"));
            builder.setReducer(new WorkflowGraphSetReducerRequest().withField("ordered").withReducer(StateReducer.APPEND));
            builder.setReducer(new WorkflowGraphSetReducerRequest().withField("sum").withReducer(StateReducer.SUM));
            graph = builder.build(new WorkflowGraphBuildRequest()).getGraph();
        }

        try (PersistenceStore store = client.openPersistenceConnector(
                new PersistenceOpenConnectorRequest().withMode(WalMode.MEMORY),
                StorageHandler.blocking(connector::handle));
             DurableWorkflow workflow = DurableWorkflow.borrow(client, store.handleId(),
                 new DurableWorkflowOptions().withWorkflowId("wf-control-flow-example"))) {
            var request = new WorkflowGraphRunRequest().withGraph(graph)
                .withInitialState(node(Map.of("items", List.of("a", "b", "c"), "score", 0)));
            var first = workflow.runGraph(request, handlers);
            int callsAfterFirst = calls.size();
            var replay = workflow.runGraph(request, handlers);
            require(first.getState().get("mapped").equals(node(List.of("a", "b", "c"))), "mapped");
            require(first.getState().get("ordered").equals(node(List.of("left", "right"))), "ordered");
            require(first.getState().get("score").asDouble() == 1, "score");
            require(replay.getState().equals(first.getState()) && calls.size() == callsAfterFirst, "replay");
            System.out.println("Connector-backed run: " + canonical(first.getState()));
            System.out.println("Replay callback additions: " + (calls.size() - callsAfterFirst));
        }
    }

    private static ToolHandler step(List<String> calls, String name, UnaryOperator<JsonNode> fn) {
        return ToolHandler.blocking((stepName, state, cancel) -> {
            calls.add(name);
            return fn.apply(state);
        });
    }

    private static void require(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 02: Durable Workflows ===");
        try (IshClient client = IshClient.open(new ClientOptions())) {
            Path directory = Files.createTempDirectory("ish-workflow-demo-");
            try {
                runOnboarding(client, directory);
            } finally {
                deleteTree(directory);
            }
            runControlFlowExample(client);
        }
    }
}
