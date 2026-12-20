/**
 * Example 02: Durable Workflows with Step Memoization and Retries.
 *
 * Demonstrates:
 * - Multi-step durable workflows built as a Graph of plain step functions and run by Workflow.runGraph
 * - Automatic step memoization (completed steps are replayed from persistence)
 * - Replay execution without re-running completed steps
 * - Parallel branches, a bounded map step and a condition loop evaluated in Rust
 * - A second workflow that keeps its records in memory (no path)
 */
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Graph, Workflow } from "ish-harness";
import { canonical } from "./helpers.mjs";

const callCount = { fetch_user: 0, enrich_profile: 0, generate_report: 0 };

// Step functions receive the workflow state and return the next state.
const fetchUser = (state) => {
  callCount.fetch_user += 1;
  return { ...state, name: "Ada Lovelace", role: "Mathematician" };
};
const enrichProfile = (state) => {
  callCount.enrich_profile += 1;
  return { ...state, projects: ["Analytical Engine", "First Algorithm"], verified: true };
};
const generateReport = (state) => {
  callCount.generate_report += 1;
  const report = `Report for ${state.name} (${state.role}): verified=${state.verified}, projects=${state.projects.join(", ")}`;
  return { ...state, report };
};

const counts = () => Object.entries(callCount).map(([name, count]) => `${name}=${count}`).join(" ");

async function runOnboarding(directory) {
  // Rust runs the steps in order, feeding each output into the next step.
  const graph = new Graph({ entry: "fetch_user" });
  graph.addNode("fetch_user", fetchUser);
  graph.addNode("enrich_profile", enrichProfile);
  graph.addNode("generate_report", generateReport);
  graph.addEdge("fetch_user", "enrich_profile");
  graph.addEdge("enrich_profile", "generate_report");
  graph.addEdge("generate_report", "END");

  const workflow = new Workflow("wf_onboarding_ada_001", { path: join(directory, "workflow.db") });
  try {
    console.log("PART 1: Durable onboarding pipeline with step memoization");
    const run1 = await workflow.runGraphAsync(graph, { user_id: "usr_ada" });
    console.log(`Run 1 report: ${/** @type {Record<string, any>} */ (run1.state).report}`);
    console.log(`Step invocations after run 1: ${counts()}`);
    const run2 = await workflow.runGraphAsync(graph, { user_id: "usr_ada" });
    console.log(`Run 2 report: ${/** @type {Record<string, any>} */ (run2.state).report}`);
    console.log(`Step invocations after replay: ${counts()}`);
  } finally {
    await workflow.closeAsync();
    graph.close();
  }
}

async function runControlFlowExample() {
  console.log("PART 2: Rust-routed fan-out, map, condition loop and replay");
  const calls = [];

  // Each node function records its call, then returns its state update.
  const step = (name, fn) => (state) => {
    calls.push(name);
    return fn(state);
  };

  const graph = new Graph({ entry: "start", max_steps: 24 });
  graph.addNode("start", step("noop", () => ({})));
  graph.addNode("left", step("left", () => ({ ordered: ["left"], sum: 1 })));
  graph.addNode("right", step("right", () => ({ ordered: ["right"], sum: 2 })));
  graph.addNode("join", step("noop", () => ({})), { join: true });
  graph.addNode("map", step("map_item", (state) => state.item), {
    kind: "map_fan_out",
    items_path: "items",
    output_key: "mapped",
    max_concurrency: 2,
  });
  graph.addNode("draft", step("increment", (state) => ({ score: (state.score ?? 0) + 0.5 })), { max_visits: 4 });
  graph.addNode("verify", step("noop", () => ({})));
  graph.addParallel("start", ["left", "right"]);
  graph.addEdge("left", "join");
  graph.addEdge("right", "join");
  graph.addEdge("join", "map");
  graph.addEdge("map", "draft");
  graph.addEdge("draft", "verify");
  graph.addBranch("verify", [{ when: { op: "lt", path: "score", value: 1.0 }, to: "draft" }], "END");
  graph.setReducer("ordered", "append");
  graph.setReducer("sum", "sum");

  // Without a path the workflow keeps its records in memory.
  const workflow = new Workflow("wf-control-flow-example");
  const initial = { items: ["a", "b", "c"], score: 0 };
  const first = await workflow.runGraphAsync(graph, initial);
  const callsAfterFirst = calls.length;
  const replay = await workflow.runGraphAsync(graph, initial);
  const state = /** @type {Record<string, any>} */ (first.state);
  if (canonical(state.mapped) !== canonical(["a", "b", "c"])) throw new Error("unexpected mapped state");
  if (canonical(state.ordered) !== canonical(["left", "right"])) throw new Error("unexpected ordered state");
  if (state.score !== 1) throw new Error("unexpected score");
  if (canonical(replay.state) !== canonical(first.state) || calls.length !== callsAfterFirst) {
    throw new Error("durable workflow replay re-executed completed callbacks");
  }
  console.log("Graph run:", canonical(first.state));
  console.log("Replay callback additions:", calls.length - callsAfterFirst);
  workflow.close();
  graph.close();
}

async function main() {
  console.log("=== Example 02: Durable Workflows ===");
  const directory = mkdtempSync(join(tmpdir(), "ish-workflow-demo-"));
  try {
    await runOnboarding(directory);
    await runControlFlowExample();
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
