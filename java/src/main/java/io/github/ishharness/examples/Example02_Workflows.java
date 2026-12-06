package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.DurableWorkflow;
import io.github.ishharness.IshClient;
import io.github.ishharness.PersistenceStore;
import io.github.ishharness.StorageConnector;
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
        try (IshClient ish = new IshClient(library);
             DurableWorkflow workflow = new DurableWorkflow(ish, "wf-data-pipeline-java")) {
            System.out.println("=== [02] ISH Java Durable Workflows & Checkpoint Replay ===");
            JsonNode input1 = MAPPER.readTree("{\"text\":\"input data record batch 1\"}");
            JsonNode step1 = workflow.runStep("extract_data", "crypto.sha256", input1, 0, null, null, false, 0, 0.5, 2.0);
            String hash1 = step1.get("output").get("sha256").asText();
            System.out.println("Step 1 (extract_data) Hash: " + hash1);

            JsonNode input2 = MAPPER.readTree("{\"text\":\"transformed record batch 1\"}");
            JsonNode step2 = workflow.runStep("transform_data", "crypto.sha256", input2, 1, null, null, false, 0, 0.5, 2.0);
            String hash2 = step2.get("output").get("sha256").asText();
            System.out.println("Step 2 (transform_data) Hash: " + hash2);

            var steps = workflow.steps();
            System.out.println("Workflow steps persisted in WAL: " + steps.size() + " completed steps.");

            runControlFlow(ish);
        }
    }

    private static void runControlFlow(IshClient client) throws Exception {
        System.out.println("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
        try (PersistenceStore store = PersistenceStore.fromConnector(client, new MemoryConnector(), "Memory", 128, "Reject");
             DurableWorkflow workflow = new DurableWorkflow(client, "wf-control-flow-example", store).entry("start")) {
            workflow.maxSteps(24).addStep("start", "noop").addStep("left", "left").addStep("right", "right")
                .addJoinStep("join", "noop").addMapStep("map", "map_item", "items", "mapped", 2)
                .addStep("draft", "increment", MAPPER.valueToTree(Map.of("max_visits", 4)))
                .addStep("verify", "noop").addParallel("start", "left", "right")
                .addEdge("left", "join").addEdge("right", "join").addEdge("join", "map")
                .addEdge("map", "draft").addEdge("draft", "verify")
                .addConditional("verify", MAPPER.readTree("[{\"when\":{\"op\":\"lt\",\"path\":\"score\",\"value\":1},\"to\":\"draft\"}]"), "END")
                .setReducer("ordered", "append").setReducer("sum", "sum");
            List<String> calls = new CopyOnWriteArrayList<>();
            DurableWorkflow.StepHandler handler = (name, state) -> {
                calls.add(name);
                return switch (name) {
                    case "left" -> MAPPER.valueToTree(Map.of("ordered", List.of("left"), "sum", 1));
                    case "right" -> MAPPER.valueToTree(Map.of("ordered", List.of("right"), "sum", 2));
                    case "map_item" -> state.path("item").deepCopy();
                    case "increment" -> MAPPER.createObjectNode().put("score", state.path("score").asDouble() + 0.5);
                    default -> MAPPER.createObjectNode();
                };
            };
            JsonNode initial = MAPPER.readTree("{\"items\":[\"a\",\"b\",\"c\"],\"score\":0}");
            JsonNode first = workflow.run(initial, handler);
            int callsAfterFirst = calls.size();
            JsonNode replay = workflow.run(initial, handler);
            if (!first.path("state").equals(replay.path("state")) || calls.size() != callsAfterFirst)
                throw new IllegalStateException("workflow replay changed state or called steps again");
            System.out.println("Connector-backed run: " + first.path("state"));
            System.out.println("Replay callback additions: " + (calls.size() - callsAfterFirst));
        }
    }

    private static final class MemoryConnector implements StorageConnector {
        private final Map<String, JsonNode> rows = new ConcurrentHashMap<>();
        private static String key(String collection, String key) { return collection + "/" + key; }
        public JsonNode get(String collection, String key) { JsonNode row = rows.get(key(collection, key)); return row == null ? null : row.deepCopy(); }
        public void put(String collection, String key, JsonNode record) { rows.put(key(collection, key), record.deepCopy()); }
        public synchronized boolean putIfUnsigned(String collection, String key, JsonNode record, BigInteger expectedRevision) {
            String id = key(collection, key); JsonNode existing = rows.get(id);
            if (expectedRevision == null ? existing != null : existing == null || !new BigInteger(existing.path("revision").asText("-1")).equals(expectedRevision)) return false;
            rows.put(id, record.deepCopy()); return true;
        }
        public List<JsonNode> queryWide(String collection, JsonNode filters, String orderBy, boolean descending, BigInteger limit) {
            List<JsonNode> found = new ArrayList<>();
            rows.forEach((id, row) -> {
                if (!id.startsWith(collection + "/")) return;
                var fields = filters.fields(); boolean match = true;
                while (fields.hasNext()) { var f = fields.next(); if (!row.path(f.getKey()).equals(f.getValue())) { match = false; break; } }
                if (match) found.add(row.deepCopy());
            });
            return limit == null || limit.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0
                    ? found : found.stream().limit(limit.longValue()).toList();
        }
        public boolean delete(String collection, String key) { return rows.remove(key(collection, key)) != null; }
    }
}
