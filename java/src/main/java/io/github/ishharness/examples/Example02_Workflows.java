package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.Cancellation;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.Condition;
import io.github.ishharness.ConditionCompare;
import io.github.ishharness.ConditionCompareOp;
import io.github.ishharness.ConditionalBranch;
import io.github.ishharness.ConditionalEdges;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.DurableWorkflowOptions;
import io.github.ishharness.GraphNode;
import io.github.ishharness.GraphNodeKind;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceCreateRequest;
import io.github.ishharness.PersistenceOpenConnectorRequest;
import io.github.ishharness.PersistenceOpenConnectorRequestMode;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.StateReducer;
import io.github.ishharness.StorageDelete;
import io.github.ishharness.StorageGet;
import io.github.ishharness.StorageHandler;
import io.github.ishharness.StoragePut;
import io.github.ishharness.StoragePutIf;
import io.github.ishharness.StorageQuery;
import io.github.ishharness.StorageRequest;
import io.github.ishharness.ToolHandler;
import io.github.ishharness.WorkflowGraph;
import io.github.ishharness.WorkflowGraphAddConditionalRequest;
import io.github.ishharness.WorkflowGraphAddEdgeRequest;
import io.github.ishharness.WorkflowGraphAddNodeRequest;
import io.github.ishharness.WorkflowGraphAddNodeRequestNode;
import io.github.ishharness.WorkflowGraphAddNodeRequestNodeKind;
import io.github.ishharness.WorkflowGraphAddParallelRequest;
import io.github.ishharness.WorkflowGraphBuildRequest;
import io.github.ishharness.WorkflowGraphBuilder;
import io.github.ishharness.WorkflowGraphCreateRequest;
import io.github.ishharness.WorkflowGraphRunRequest;
import io.github.ishharness.WorkflowGraphSetReducerRequest;
import io.github.ishharness.WorkflowGraphSetReducerRequestReducer;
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
        private final Map<String, Map<String, JsonNode>> rows = new LinkedHashMap<>();

        private static String rowKey(String collection, String key) {
            return collection + "\u0000" + key;
        }

        private static String collectionOf(String rowKey) {
            return rowKey.substring(0, rowKey.indexOf('\u0000'));
        }

        synchronized JsonNode handle(StorageRequest request, Cancellation cancel) {
            // Dispatch on the request's op string: get, put, put_if, query or delete. The union decodes
            // a delete request as the same shape as a get, so the op, not the type, tells them apart.
            String op = switch (request) {
                case StorageGet r -> r.op().orElse("");
                case StoragePut r -> r.op().orElse("");
                case StoragePutIf r -> r.op().orElse("");
                case StorageQuery r -> r.op().orElse("");
                case StorageDelete r -> r.op().orElse("");
                default -> throw new IllegalArgumentException("unsupported storage request: " + request);
            };
            switch (op) {
                case "get" -> {
                    var r = (StorageGet) request;
                    Map<String, JsonNode> row = rows.get(rowKey(r.collection().orElseThrow(), r.key().orElseThrow()));
                    return row == null ? NullNode.instance : node(row);
                }
                case "put" -> {
                    var r = (StoragePut) request;
                    rows.put(rowKey(r.collection().orElseThrow(), r.key().orElseThrow()), new HashMap<>(r.record().orElseThrow()));
                    return NullNode.instance;
                }
                case "put_if" -> {
                    var r = (StoragePutIf) request;
                    String id = rowKey(r.collection().orElseThrow(), r.key().orElseThrow());
                    Map<String, JsonNode> current = rows.get(id);
                    Long revision = current != null && current.get("revision") != null && !current.get("revision").isNull()
                        ? current.get("revision").asLong() : null;
                    if (!Objects.equals(revision, r.expectedRevision().orElse(null))) {
                        return node(false);
                    }
                    rows.put(id, new HashMap<>(r.record().orElseThrow()));
                    return node(true);
                }
                case "query" -> {
                    var r = (StorageQuery) request;
                    Map<String, JsonNode> filters = r.filters().orElse(Map.of());
                    List<Map<String, JsonNode>> found = new ArrayList<>();
                    rows.forEach((id, row) -> {
                        if (collectionOf(id).equals(r.collection().orElseThrow())
                            && filters.entrySet().stream().allMatch(f -> f.getValue().equals(row.getOrDefault(f.getKey(), NullNode.instance)))) {
                            found.add(row);
                        }
                    });
                    r.orderBy().ifPresent(field -> {
                        Comparator<Map<String, JsonNode>> order = Comparator
                            .comparing((Map<String, JsonNode> row) -> row.get(field) == null || row.get(field).isNull())
                            .thenComparing((a, b) -> compare(a.get(field), b.get(field)));
                        found.sort(r.descending().orElse(false) ? order.reversed() : order);
                    });
                    List<Map<String, JsonNode>> limited = r.limit().isPresent()
                        ? found.subList(0, (int) Math.min(found.size(), r.limit().get())) : found;
                    return node(limited);
                }
                case "delete" -> {
                    var r = (StorageGet) request;
                    return node(rows.remove(rowKey(r.collection().orElseThrow(), r.key().orElseThrow())) != null);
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
        builder.addNode(new WorkflowGraphAddNodeRequest().withNode(new WorkflowGraphAddNodeRequestNode()
            .withId(nodeId).withKind(WorkflowGraphAddNodeRequestNodeKind.STEP).withHandler(nodeId)
            .withJoin(join).withMaxVisits(maxVisits)));
    }

    private static void addEdge(WorkflowGraphBuilder builder, String source, String target) {
        builder.addEdge(new WorkflowGraphAddEdgeRequest().withFrom(source).withTo(target));
    }

    private static String counts() {
        List<String> parts = new ArrayList<>();
        CALL_COUNT.forEach((name, count) -> parts.add(name + "=" + count));
        return String.join(" ", parts);
    }

    /**
     * The built graph comes back as a JSON object and the run request takes it typed. The SDK exposes
     * no public decoder for its typed members, so this example maps the members it uses.
     */
    private static WorkflowGraph graph(Map<String, JsonNode> built) {
        List<GraphNode> nodes = new ArrayList<>();
        built.get("nodes").forEach(item -> {
            GraphNode next = new GraphNode()
                .withId(item.get("id").asText())
                .withKind(new GraphNodeKind(item.get("kind").asText()))
                .withHandler(item.get("handler").asText());
            if (item.has("join")) next = next.withJoin(item.get("join").asBoolean());
            if (item.has("max_visits")) next = next.withMaxVisits(item.get("max_visits").asLong());
            if (item.has("items_path")) next = next.withItemsPath(item.get("items_path").asText());
            if (item.has("output_key")) next = next.withOutputKey(item.get("output_key").asText());
            if (item.has("max_concurrency")) next = next.withMaxConcurrency(item.get("max_concurrency").asLong());
            nodes.add(next);
        });
        Function<JsonNode, Map<String, List<String>>> lists = object -> {
            Map<String, List<String>> out = new LinkedHashMap<>();
            object.fields().forEachRemaining(e -> {
                List<String> targets = new ArrayList<>();
                e.getValue().forEach(target -> targets.add(target.asText()));
                out.put(e.getKey(), targets);
            });
            return out;
        };
        WorkflowGraph result = new WorkflowGraph()
            .withEntry(built.get("entry").asText())
            .withNodes(nodes)
            .withEdges(lists.apply(built.get("edges")));
        if (built.containsKey("max_steps")) result = result.withMaxSteps(built.get("max_steps").asLong());
        if (built.containsKey("parallel_edges")) result = result.withParallelEdges(lists.apply(built.get("parallel_edges")));
        if (built.containsKey("conditional_edges")) {
            Map<String, ConditionalEdges> conditional = new LinkedHashMap<>();
            built.get("conditional_edges").fields().forEachRemaining(e -> {
                List<ConditionalBranch> branches = new ArrayList<>();
                e.getValue().get("branches").forEach(branch -> {
                    JsonNode when = branch.get("when");
                    Condition condition = new ConditionCompare()
                        .withOp(new ConditionCompareOp(when.get("op").asText()))
                        .withPath(when.get("path").asText())
                        .withValue(when.get("value"));
                    branches.add(new ConditionalBranch().withWhen(condition).withTo(branch.get("to").asText()));
                });
                conditional.put(e.getKey(), new ConditionalEdges().withBranches(branches).withDefault(e.getValue().get("default").asText()));
            });
            result = result.withConditionalEdges(conditional);
        }
        if (built.containsKey("reducers")) {
            Map<String, StateReducer> reducers = new LinkedHashMap<>();
            built.get("reducers").fields().forEachRemaining(e -> reducers.put(e.getKey(), new StateReducer(e.getValue().asText())));
            result = result.withReducers(reducers);
        }
        return result;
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
            graph = graph(builder.build(new WorkflowGraphBuildRequest()).graph());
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
            var run1 = workflow.runGraph(request, handlers, null);
            System.out.println("Run 1 report: " + run1.state().get("report").asText());
            System.out.println("Step invocations after run 1: " + counts());
            var run2 = workflow.runGraph(request, handlers, null);
            System.out.println("Run 2 report: " + run2.state().get("report").asText());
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
            builder.addNode(new WorkflowGraphAddNodeRequest().withNode(new WorkflowGraphAddNodeRequestNode()
                .withId("map").withKind(WorkflowGraphAddNodeRequestNodeKind.MAP_FAN_OUT).withHandler("map")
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
                    .withWhen(new ConditionCompare().withOp(ConditionCompareOp.LT).withPath("score").withValue(node(1.0)))
                    .withTo("draft")))
                .withDefault("END"));
            builder.setReducer(new WorkflowGraphSetReducerRequest().withField("ordered").withReducer(WorkflowGraphSetReducerRequestReducer.APPEND));
            builder.setReducer(new WorkflowGraphSetReducerRequest().withField("sum").withReducer(WorkflowGraphSetReducerRequestReducer.SUM));
            graph = graph(builder.build(new WorkflowGraphBuildRequest()).graph());
        }

        try (PersistenceStore store = client.openPersistenceConnector(
                new PersistenceOpenConnectorRequest().withMode(PersistenceOpenConnectorRequestMode.MEMORY),
                StorageHandler.blocking(connector::handle));
             DurableWorkflow workflow = DurableWorkflow.borrow(client, store.handleId(),
                 new DurableWorkflowOptions().withWorkflowId("wf-control-flow-example"))) {
            var request = new WorkflowGraphRunRequest().withGraph(graph)
                .withInitialState(node(Map.of("items", List.of("a", "b", "c"), "score", 0)));
            var first = workflow.runGraph(request, handlers, null);
            int callsAfterFirst = calls.size();
            var replay = workflow.runGraph(request, handlers, null);
            require(first.state().get("mapped").equals(node(List.of("a", "b", "c"))), "mapped");
            require(first.state().get("ordered").equals(node(List.of("left", "right"))), "ordered");
            require(first.state().get("score").asDouble() == 1, "score");
            require(replay.state().equals(first.state()) && calls.size() == callsAfterFirst, "replay");
            System.out.println("Connector-backed run: " + canonical(first.state()));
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
