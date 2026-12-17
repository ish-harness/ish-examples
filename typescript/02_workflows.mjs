/**
 * Example 02: Durable Workflows with Step Memoization and Retries.
 *
 * Demonstrates:
 * - Multi-step durable workflows built with WorkflowGraphBuilder and run by DurableWorkflow.runGraph
 * - Automatic step memoization (completed steps are replayed from persistence)
 * - Replay execution without re-running completed steps
 * - Parallel branches, a bounded map step and a condition loop evaluated in Rust
 * - A host storage connector that keeps the workflow records in memory
 */
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DurableWorkflow, IshClient, StorageHandler, ToolHandler, WorkflowGraphBuilder } from "ish-harness";
import { canonical } from "./helpers.mjs";

const callCount = { fetch_user: 0, enrich_profile: 0, generate_report: 0 };

// Step handlers receive the step name and the workflow state and return the next state.
const fetchUser = async (name, state) => {
  callCount.fetch_user += 1;
  return { ...state, name: "Ada Lovelace", role: "Mathematician" };
};
const enrichProfile = async (name, state) => {
  callCount.enrich_profile += 1;
  return { ...state, projects: ["Analytical Engine", "First Algorithm"], verified: true };
};
const generateReport = async (name, state) => {
  callCount.generate_report += 1;
  const report = `Report for ${state.name} (${state.role}): verified=${state.verified}, projects=${state.projects.join(", ")}`;
  return { ...state, report };
};

/** Example host storage adapter; Rust retains WAL and workflow semantics. */
class MemoryConnector {
  rows = new Map();

  id(collection, key) {
    return `${collection}\0${key}`;
  }

  handle = (request) => {
    // Dispatch on request.op: get, put, put_if, query or delete.
    const id = this.id(request.collection, request.key);
    switch (request.op) {
      case "get":
        return this.rows.has(id) ? structuredClone(this.rows.get(id)) : null;
      case "put":
        this.rows.set(id, structuredClone(request.record));
        return null;
      case "put_if": {
        const revision = this.rows.get(id)?.revision ?? null;
        if (revision !== (request.expected_revision ?? null)) return false;
        this.rows.set(id, structuredClone(request.record));
        return true;
      }
      case "query": {
        const filters = request.filters ?? {};
        const rows = [...this.rows.entries()]
          .filter(([rowId, row]) => rowId.startsWith(`${request.collection}\0`)
            && Object.entries(filters).every(([name, value]) => row[name] === value))
          .map(([, row]) => structuredClone(row));
        if (request.order_by) {
          const field = request.order_by;
          const sign = request.descending ? -1 : 1;
          const rank = (row) => (row[field] === undefined || row[field] === null ? 1 : 0);
          rows.sort((a, b) => sign * (rank(a) - rank(b) || (a[field] < b[field] ? -1 : a[field] > b[field] ? 1 : 0)));
        }
        return request.limit != null ? rows.slice(0, request.limit) : rows;
      }
      case "delete":
        return this.rows.delete(id);
      default:
        throw new Error(`unsupported storage request: ${JSON.stringify(request)}`);
    }
  };
}

function addStep(builder, nodeId, options = {}) {
  builder.addNode({ node: { id: nodeId, kind: "step", handler: nodeId, ...options } });
}

function addEdge(builder, source, target) {
  builder.addEdge({ from: source, to: target });
}

const counts = () => Object.entries(callCount).map(([name, count]) => `${name}=${count}`).join(" ");

async function runOnboarding(client, directory) {
  // Rust runs the steps in order, feeding each output into the next step.
  const builder = WorkflowGraphBuilder.create(client, { entry: "fetch_user" });
  for (const step of ["fetch_user", "enrich_profile", "generate_report"]) addStep(builder, step);
  addEdge(builder, "fetch_user", "enrich_profile");
  addEdge(builder, "enrich_profile", "generate_report");
  addEdge(builder, "generate_report", "END");
  const graph = builder.build({}).graph;
  builder.close();

  const workflow = await DurableWorkflow.createAsync(
    client,
    { path: join(directory, "workflow.db") },
    { workflow_id: "wf_onboarding_ada_001" },
  );
  const handlers = {
    fetch_user: ToolHandler.asynchronous(fetchUser),
    enrich_profile: ToolHandler.asynchronous(enrichProfile),
    generate_report: ToolHandler.asynchronous(generateReport),
  };
  try {
    console.log("PART 1: Durable onboarding pipeline with step memoization");
    const run1 = await workflow.runGraphAsync({ graph, initial_state: { user_id: "usr_ada" } }, handlers);
    console.log(`Run 1 report: ${/** @type {Record<string, any>} */ (run1.state).report}`);
    console.log(`Step invocations after run 1: ${counts()}`);
    const run2 = await workflow.runGraphAsync({ graph, initial_state: { user_id: "usr_ada" } }, handlers);
    console.log(`Run 2 report: ${/** @type {Record<string, any>} */ (run2.state).report}`);
    console.log(`Step invocations after replay: ${counts()}`);
  } finally {
    await workflow.closeAsync();
  }
}

async function runControlFlowExample(client) {
  console.log("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
  const connector = new MemoryConnector();
  const store = await client.openPersistenceConnectorAsync({ mode: "Memory" }, StorageHandler.blocking(connector.handle));
  const calls = [];

  const step = (name, fn) => ToolHandler.blocking((_name, state) => {
    calls.push(name);
    return fn(state);
  });

  const handlers = {
    start: step("noop", () => ({})),
    left: step("left", () => ({ ordered: ["left"], sum: 1 })),
    right: step("right", () => ({ ordered: ["right"], sum: 2 })),
    join: step("noop", () => ({})),
    map: step("map_item", (state) => state.item),
    draft: step("increment", (state) => ({ score: (state.score ?? 0) + 0.5 })),
    verify: step("noop", () => ({})),
  };

  const builder = WorkflowGraphBuilder.create(client, { entry: "start", max_steps: 24 });
  addStep(builder, "start");
  addStep(builder, "left");
  addStep(builder, "right");
  addStep(builder, "join", { join: true });
  builder.addNode({
    node: { id: "map", kind: "map_fan_out", handler: "map", items_path: "items", output_key: "mapped", max_concurrency: 2 },
  });
  addStep(builder, "draft", { max_visits: 4 });
  addStep(builder, "verify");
  builder.addParallel({ from: "start", targets: ["left", "right"] });
  addEdge(builder, "left", "join");
  addEdge(builder, "right", "join");
  addEdge(builder, "join", "map");
  addEdge(builder, "map", "draft");
  addEdge(builder, "draft", "verify");
  builder.addConditional({
    from: "verify",
    branches: [{ when: { op: "lt", path: "score", value: 1.0 }, to: "draft" }],
    default: "END",
  });
  builder.setReducer({ field: "ordered", reducer: "append" });
  builder.setReducer({ field: "sum", reducer: "sum" });
  const graph = builder.build({}).graph;
  builder.close();

  const workflow = DurableWorkflow.borrow(client, store.handleId(), { workflow_id: "wf-control-flow-example" });
  const initial = { items: ["a", "b", "c"], score: 0 };
  const request = { graph, initial_state: initial };
  const first = await workflow.runGraphAsync(request, handlers);
  const callsAfterFirst = calls.length;
  const replay = await workflow.runGraphAsync(request, handlers);
  const state = /** @type {Record<string, any>} */ (first.state);
  if (canonical(state.mapped) !== canonical(["a", "b", "c"])) throw new Error("unexpected mapped state");
  if (canonical(state.ordered) !== canonical(["left", "right"])) throw new Error("unexpected ordered state");
  if (state.score !== 1) throw new Error("unexpected score");
  if (canonical(replay.state) !== canonical(first.state) || calls.length !== callsAfterFirst) {
    throw new Error("durable workflow replay re-executed completed callbacks");
  }
  console.log("Connector-backed run:", canonical(first.state));
  console.log("Replay callback additions:", calls.length - callsAfterFirst);
  store.close();
}

async function main() {
  console.log("=== Example 02: Durable Workflows ===");
  const client = await IshClient.openAsync({});
  const directory = mkdtempSync(join(tmpdir(), "ish-workflow-demo-"));
  try {
    await runOnboarding(client, directory);
    await runControlFlowExample(client);
  } finally {
    await client.closeAsync();
    rmSync(directory, { recursive: true, force: true });
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
