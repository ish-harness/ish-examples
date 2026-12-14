/**
 * Example 02: Durable Workflows with Step Memoization and Replay.
 *
 * Demonstrates:
 * - Multi-step durable workflows using the DurableWorkflow graph builder
 * - Automatic step memoization (cached step execution from SQLite WAL)
 * - Replay execution without re-running completed steps
 * - Rust-routed fan-out, a bounded map and a condition loop over a host storage connector
 */
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Condition, DurableWorkflow, IshClient, PersistenceStore } from "ish-harness";
import { canonical } from "./helpers.mjs";

const callCount = { fetch_user: 0, enrich_profile: 0, generate_report: 0 };
const counts = () => Object.entries(callCount).map(([name, count]) => `${name}=${count}`).join(" ");

// Step callbacks receive the workflow state and return the next state.
const fetchUser = async (state) => {
  callCount.fetch_user += 1;
  return { ...state, name: "Ada Lovelace", role: "Mathematician" };
};
const enrichProfile = async (state) => {
  callCount.enrich_profile += 1;
  return { ...state, projects: ["Analytical Engine", "First Algorithm"], verified: true };
};
const generateReport = async (state) => {
  callCount.generate_report += 1;
  return { ...state, report: `Report for ${state.name} (${state.role}): verified=${state.verified}, projects=${state.projects.join(", ")}` };
};

/** Example host storage adapter; Rust retains WAL and workflow semantics. */
class MemoryConnector {
  rows = new Map();
  key(collection, key) { return `${collection}\0${key}`; }
  get(collection, key) { return this.rows.get(this.key(collection, key)) ?? null; }
  put(collection, key, record) { this.rows.set(this.key(collection, key), structuredClone(record)); }
  putIf(collection, key, record, expectedRevision) {
    const id = this.key(collection, key), current = this.rows.get(id);
    if (expectedRevision === undefined ? current !== undefined : current?.revision !== expectedRevision) return false;
    this.rows.set(id, structuredClone(record));
    return true;
  }
  query(collection, filters, orderBy, descending, limit) {
    const rows = [...this.rows.entries()]
      .filter(([id, row]) => id.startsWith(`${collection}\0`) && Object.entries(filters).every(([name, value]) => row[name] === value))
      .map(([, row]) => structuredClone(row));
    if (orderBy) rows.sort((a, b) => (a[orderBy] < b[orderBy] ? -1 : a[orderBy] > b[orderBy] ? 1 : 0) * (descending ? -1 : 1));
    return limit === undefined ? rows : rows.slice(0, limit);
  }
  delete(collection, key) { return this.rows.delete(this.key(collection, key)); }
}

async function runOnboarding(ish, persistence) {
  // Rust runs the steps in order, feeding each output into the next step.
  const pipeline = new DurableWorkflow(ish, "wf_onboarding_ada_001", { persistence })
    .entry("fetch_user")
    .addStep("fetch_user", fetchUser)
    .addStep("enrich_profile", enrichProfile)
    .addStep("generate_report", generateReport)
    .addEdge("fetch_user", "enrich_profile")
    .addEdge("enrich_profile", "generate_report")
    .addEdge("generate_report", "END");
  console.log("PART 1: Durable onboarding pipeline with step memoization");
  const run1 = (await pipeline.runAsync({ user_id: "usr_ada" })).state;
  console.log(`Run 1 report: ${run1.report}`);
  console.log(`Step invocations after run 1: ${counts()}`);
  const run2 = (await pipeline.runAsync({ user_id: "usr_ada" })).state;
  console.log(`Run 2 report: ${run2.report}`);
  console.log(`Step invocations after replay: ${counts()}`);
}

async function runControlFlow(ish) {
  console.log("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
  const store = ish.openStorageConnector(new MemoryConnector(), { mode: "Memory" });
  const calls = [];
  const step = (name, fn) => async (state) => { calls.push(name); return fn(state); };
  const workflow = new DurableWorkflow(ish, "wf-control-flow-example", { persistence: store })
    .entry("start")
    .maxSteps(24)
    .addStep("start", step("noop", () => ({})))
    .addStep("left", step("left", () => ({ ordered: ["left"], sum: 1 })))
    .addStep("right", step("right", () => ({ ordered: ["right"], sum: 2 })))
    .addJoinStep("join", step("noop", () => ({})))
    .addMapStep("map", step("map_item", async (state) => { await new Promise((resolve) => setTimeout(resolve, 2)); return state.item; }), "items", "mapped", 2)
    .addStep("draft", step("increment", (state) => ({ score: Number(state.score ?? 0) + 0.5 })), { maxVisits: 4 })
    .addStep("verify", step("noop", () => ({})))
    .addParallel("start", "left", "right")
    .addEdge("left", "join").addEdge("right", "join")
    .addEdge("join", "map").addEdge("map", "draft").addEdge("draft", "verify")
    .addConditional("verify", [{ when: Condition.lt("score", 1), to: "draft" }], "END")
    .setReducer("ordered", "append").setReducer("sum", "sum");
  const initial = { items: ["a", "b", "c"], score: 0 };
  try {
    const first = await workflow.runAsync(initial);
    const afterFirst = calls.length;
    const replay = await workflow.runAsync(initial);
    if (canonical(replay.state) !== canonical(first.state) || calls.length !== afterFirst) {
      throw new Error("durable workflow replay re-executed completed callbacks");
    }
    console.log(`Connector-backed run: ${canonical(first.state)}`);
    console.log(`Replay callback additions: ${calls.length - afterFirst}`);
  } finally {
    workflow.close();
    store.close();
  }
}

async function main() {
  console.log("=== Example 02: Durable Workflows ===");
  const ish = new IshClient();
  const directory = mkdtempSync(join(tmpdir(), "ish-workflow-demo-"));
  try {
    const persistence = new PersistenceStore(ish, { path: join(directory, "workflow.db") });
    try {
      await runOnboarding(ish, persistence);
    } finally {
      persistence.close();
    }
    await runControlFlow(ish);
  } finally {
    ish.close();
    rmSync(directory, { recursive: true, force: true });
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
