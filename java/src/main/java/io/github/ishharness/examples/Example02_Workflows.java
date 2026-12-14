package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.Callbacks;
import io.github.ishharness.Condition;
import io.github.ishharness.ConditionalBranch;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceCreateRequest;
import io.github.ishharness.PersistenceOpenConnectorRequest;
import io.github.ishharness.PersistenceOpenConnectorRequestMode;
import io.github.ishharness.PersistenceOpenConnectorRequestOverflowPolicy;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.StateReducer;
import io.github.ishharness.StorageConnector;
import io.github.ishharness.WorkflowGraphRunResponse;
import io.github.ishharness.WorkflowStepOptions;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

public final class Example02_Workflows {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 02: Durable Workflows ===");
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            Path directory = Files.createTempDirectory("ish-workflow-demo-");
            try {
                try (PersistenceStore persistence = new PersistenceStore(ish,
                        PersistenceCreateRequest.builder().path(directory.resolve("workflow.db").toString()).build())) {
                    runOnboarding(ish, persistence);
                }
                runControlFlow(ish);
            } finally {
                try (var files = Files.walk(directory)) {
                    files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
    }

    private static void runOnboarding(IshClient ish, PersistenceStore persistence) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("fetch_user", 0);
        counts.put("enrich_profile", 0);
        counts.put("generate_report", 0);
        // Step callbacks receive the workflow state and return the next state.
        java.util.function.BiFunction<String, java.util.function.Consumer<ObjectNode>, Callbacks.JsonHandler> step = (name, update) -> state -> {
            counts.merge(name, 1, Integer::sum);
            ObjectNode next = ((ObjectNode) state).deepCopy();
            update.accept(next);
            return next;
        };
        try (DurableWorkflow workflow = new DurableWorkflow(ish, "wf_onboarding_ada_001", persistence)) {
            // Rust runs the steps in order, feeding each output into the next step.
            workflow.entry("fetch_user")
                .addStep("fetch_user", step.apply("fetch_user", next -> { next.put("name", "Ada Lovelace"); next.put("role", "Mathematician"); }), null)
                .addStep("enrich_profile", step.apply("enrich_profile", next -> {
                    next.putArray("projects").add("Analytical Engine").add("First Algorithm");
                    next.put("verified", true);
                }), null)
                .addStep("generate_report", step.apply("generate_report", next -> {
                    String projects = StreamSupport.stream(next.get("projects").spliterator(), false).map(JsonNode::asText).collect(Collectors.joining(", "));
                    next.put("report", "Report for " + next.get("name").asText() + " (" + next.get("role").asText() + "): verified="
                        + next.get("verified").asBoolean() + ", projects=" + projects);
                }), null)
                .addEdge("fetch_user", "enrich_profile")
                .addEdge("enrich_profile", "generate_report")
                .addEdge("generate_report", "END");

            System.out.println("PART 1: Durable onboarding pipeline with step memoization");
            WorkflowGraphRunResponse run1 = workflow.run(Map.of("user_id", "usr_ada"));
            System.out.println("Run 1 report: " + MAPPER.valueToTree(run1.state()).get("report").asText());
            System.out.println("Step invocations after run 1: " + summary(counts));
            WorkflowGraphRunResponse run2 = workflow.run(Map.of("user_id", "usr_ada"));
            System.out.println("Run 2 report: " + MAPPER.valueToTree(run2.state()).get("report").asText());
            System.out.println("Step invocations after replay: " + summary(counts));
        }
    }

    private static String summary(Map<String, Integer> counts) {
        return counts.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(" "));
    }

    private static void runControlFlow(IshClient client) throws Exception {
        System.out.println("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
        try (PersistenceStore store = client.openStorageConnector(PersistenceOpenConnectorRequest.builder()
                .mode(PersistenceOpenConnectorRequestMode.MEMORY).capacity(128L)
                .overflowPolicy(PersistenceOpenConnectorRequestOverflowPolicy.REJECT).build(), new MemoryConnector());
             DurableWorkflow workflow = new DurableWorkflow(client, "wf-control-flow-example", store)) {
            AtomicInteger calls = new AtomicInteger();
            java.util.function.Function<Callbacks.JsonHandler, Callbacks.JsonHandler> step = fn -> state -> {
                calls.incrementAndGet();
                return fn.handle(state);
            };
            Callbacks.JsonHandler noop = step.apply(state -> Map.of());
            workflow.entry("start").maxSteps(24)
                .addStep("start", noop, null)
                .addStep("left", step.apply(state -> Map.of("ordered", List.of("left"), "sum", 1)), null)
                .addStep("right", step.apply(state -> Map.of("ordered", List.of("right"), "sum", 2)), null)
                .addJoinStep("join", noop, null)
                .addMapStep("map", step.apply(state -> { Thread.sleep(2); return state.get("item"); }), "items", "mapped", 2L, null)
                .addStep("draft", step.apply(state -> Map.of("score", state.get("score").asDouble() + 0.5)),
                    WorkflowStepOptions.builder().maxVisits(4L).build())
                .addStep("verify", noop, null)
                .addParallel("start", "left", "right")
                .addEdge("left", "join").addEdge("right", "join")
                .addEdge("join", "map").addEdge("map", "draft").addEdge("draft", "verify")
                .addConditional("verify", List.of(ConditionalBranch.builder().when(Condition.lt("score", 1)).to("draft").build()), "END")
                .setReducer("ordered", StateReducer.APPEND).setReducer("sum", StateReducer.SUM);
            Map<String, Object> initial = Map.of("items", List.of("a", "b", "c"), "score", 0);
            WorkflowGraphRunResponse first = workflow.run(initial);
            int afterFirst = calls.get();
            WorkflowGraphRunResponse replay = workflow.run(initial);
            if (!canonical(first.state()).equals(canonical(replay.state())) || calls.get() != afterFirst)
                throw new IllegalStateException("workflow replay changed state or called steps again");
            System.out.println("Connector-backed run: " + canonical(first.state()));
            System.out.println("Replay callback additions: " + (calls.get() - afterFirst));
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
