package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Example 02: Durable Workflows with Step Memoization and Retries.
 *
 * <ul>
 *   <li>Multi-step durable workflows: a Graph of plain step functions run by Workflow.runGraph
 *   <li>Automatic step memoization (completed steps are replayed from persistence)
 *   <li>Replay execution without re-running completed steps
 *   <li>Parallel branches, a bounded map step and a condition loop evaluated in Rust
 *   <li>A second workflow that keeps its records in memory (no path)
 * </ul>
 */
public final class Example02_Workflows {
    private static final Map<String, Integer> CALL_COUNT = new LinkedHashMap<>();

    static {
        CALL_COUNT.put("fetch_user", 0);
        CALL_COUNT.put("enrich_profile", 0);
        CALL_COUNT.put("generate_report", 0);
    }

    // Step functions receive the workflow state and return the next state.
    private static ObjectNode copy(JsonNode state) {
        return ((ObjectNode) state).deepCopy();
    }

    private static Object fetchUser(JsonNode state, Cancellation cancellation) {
        CALL_COUNT.merge("fetch_user", 1, Integer::sum);
        return copy(state).put("name", "Ada Lovelace").put("role", "Mathematician");
    }

    private static Object enrichProfile(JsonNode state, Cancellation cancellation) {
        CALL_COUNT.merge("enrich_profile", 1, Integer::sum);
        ObjectNode next = copy(state);
        next.set("projects", node(List.of("Analytical Engine", "First Algorithm")));
        return next.put("verified", true);
    }

    private static Object generateReport(JsonNode state, Cancellation cancellation) {
        CALL_COUNT.merge("generate_report", 1, Integer::sum);
        List<String> projects = new ArrayList<>();
        state.get("projects").forEach(project -> projects.add(project.asText()));
        String report = "Report for " + state.get("name").asText() + " (" + state.get("role").asText() + "): verified="
            + state.get("verified").asBoolean() + ", projects=" + String.join(", ", projects);
        return copy(state).put("report", report);
    }

    private static String counts() {
        List<String> parts = new ArrayList<>();
        CALL_COUNT.forEach((name, count) -> parts.add(name + "=" + count));
        return String.join(" ", parts);
    }

    private static void runOnboarding(Path directory) throws Exception {
        // Rust runs the steps in order, feeding each output into the next step.
        try (Graph graph = new Graph(new GraphOptions().withEntry("fetch_user"));
             Workflow workflow = new Workflow("wf_onboarding_ada_001", new WorkflowOptions().withPath(directory.resolve("workflow.db").toString()))) {
            graph.addNode("fetch_user", Example02_Workflows::fetchUser);
            graph.addNode("enrich_profile", Example02_Workflows::enrichProfile);
            graph.addNode("generate_report", Example02_Workflows::generateReport);
            graph.addEdge("fetch_user", "enrich_profile");
            graph.addEdge("enrich_profile", "generate_report");
            graph.addEdge("generate_report", "END");

            System.out.println("PART 1: Durable onboarding pipeline with step memoization");
            JsonNode initialState = node(Map.of("user_id", "usr_ada"));
            var run1 = workflow.runGraph(graph, initialState);
            System.out.println("Run 1 report: " + state(run1).get("report").asText());
            System.out.println("Step invocations after run 1: " + counts());
            var run2 = workflow.runGraph(graph, initialState);
            System.out.println("Run 2 report: " + state(run2).get("report").asText());
            System.out.println("Step invocations after replay: " + counts());
        }
    }

    /** Records which step function ran and returns its result. */
    private static Object step(List<String> calls, String name, Object result) {
        calls.add(name);
        return result;
    }

    private static void runControlFlowExample() throws Exception {
        System.out.println("PART 2: Rust-routed fan-out, map, condition loop and replay");
        List<String> calls = new CopyOnWriteArrayList<>();

        try (Graph graph = new Graph(new GraphOptions().withEntry("start").withMaxSteps(24L))) {
            graph.addNode("start", (state, cancellation) -> step(calls, "noop", Map.of()));
            graph.addNode("left", (state, cancellation) -> step(calls, "left", Map.of("ordered", List.of("left"), "sum", 1)));
            graph.addNode("right", (state, cancellation) -> step(calls, "right", Map.of("ordered", List.of("right"), "sum", 2)));
            graph.addNode("join", (state, cancellation) -> step(calls, "noop", Map.of()), new WorkflowGraphAddNodeRequest().withJoin(true));
            graph.addNode("map", (state, cancellation) -> step(calls, "map_item", state.get("item")),
                new WorkflowGraphAddNodeRequest().withKind(NodeKind.MAP_FAN_OUT).withItemsPath("items").withOutputKey("mapped").withMaxConcurrency(2L));
            graph.addNode("draft", (state, cancellation) -> step(calls, "increment", Map.of("score", state.path("score").asDouble(0) + 0.5)),
                new WorkflowGraphAddNodeRequest().withMaxVisits(4L));
            graph.addNode("verify", (state, cancellation) -> step(calls, "noop", Map.of()));
            graph.addParallel("start", List.of("left", "right"));
            graph.addEdge("left", "join");
            graph.addEdge("right", "join");
            graph.addEdge("join", "map");
            graph.addEdge("map", "draft");
            graph.addEdge("draft", "verify");
            graph.addBranch("verify", List.of(new ConditionalBranch()
                    .withWhen(new ConditionCompare().withOp(CompareOperator.LT).withPath("score").withValue(node(1.0)))
                    .withTo("draft")),
                "END");
            graph.setReducer("ordered", StateReducer.APPEND);
            graph.setReducer("sum", StateReducer.SUM);

            try (Workflow workflow = new Workflow("wf-control-flow-example", new WorkflowOptions())) {
                JsonNode initialState = node(Map.of("items", List.of("a", "b", "c"), "score", 0));
                var first = workflow.runGraph(graph, initialState);
                int callsAfterFirst = calls.size();
                var replay = workflow.runGraph(graph, initialState);
                require(state(first).get("mapped").equals(node(List.of("a", "b", "c"))), "mapped");
                require(state(first).get("ordered").equals(node(List.of("left", "right"))), "ordered");
                require(state(first).get("score").asDouble() == 1, "score");
                require(state(replay).equals(state(first)) && calls.size() == callsAfterFirst, "replay");
                System.out.println("Graph run: " + canonical(state(first)));
                System.out.println("Replay callback additions: " + (calls.size() - callsAfterFirst));
            }
        }
    }

    /** The final workflow state as a JSON object. */
    private static JsonNode state(WorkflowGraphRunResponse run) {
        return node(run.getState() == null ? Map.of() : run.getState());
    }

    private static void require(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 02: Durable Workflows ===");
        Path directory = Files.createTempDirectory("ish-workflow-demo-");
        try {
            runOnboarding(directory);
        } finally {
            deleteTree(directory);
        }
        runControlFlowExample();
    }
}
