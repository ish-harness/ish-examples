/**
 * Example 02: Durable Workflows in TypeScript
 *
 * Demonstrates deterministic, crash-resilient multi-step workflows with step
 * memoization, exponential backoff retries, and SQLite WAL recovery.
 */

import { IshClient, DurableWorkflow, openStorageConnector, workflowCondition } from "ish-harness";

class MemoryConnector {
  rows = new Map();
  key(collection, key) { return `${collection}\0${key}`; }
  get(collection, key) { return this.rows.get(this.key(collection, key)) ?? null; }
  put(collection, key, record) { this.rows.set(this.key(collection, key), structuredClone(record)); }
  putIf(collection, key, record, expectedRevision) {
    const id = this.key(collection, key), current = this.rows.get(id);
    if (expectedRevision === undefined ? current !== undefined : current?.revision !== expectedRevision) return false;
    this.rows.set(id, structuredClone(record)); return true;
  }
  query(collection, filters, orderBy, descending, limit) {
    let rows = [...this.rows.entries()].filter(([id, row]) => id.startsWith(`${collection}\0`) &&
      Object.entries(filters).every(([name, value]) => row[name] === value)).map(([, row]) => structuredClone(row));
    if (orderBy) rows.sort((a, b) => (a[orderBy] < b[orderBy] ? -1 : a[orderBy] > b[orderBy] ? 1 : 0) * (descending ? -1 : 1));
    return limit === undefined ? rows : rows.slice(0, limit);
  }
  delete(collection, key) { return this.rows.delete(this.key(collection, key)); }
}

async function runControlFlowExample(client) {
  console.log("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
  const store = openStorageConnector(client, new MemoryConnector(), { mode: "Memory" });
  const wf = DurableWorkflow.withPersistenceStore(store, "wf-control-flow-example").entry("start").maxSteps(24)
    .addStep("start", "noop").addStep("left", "left").addStep("right", "right")
    .addJoinStep("join", "noop").addMapStep("map", "map_item", "items", "mapped", 2)
    .addStep("draft", "increment", { max_visits: 4 }).addStep("verify", "noop")
    .addParallel("start", "left", "right").addEdge("left", "join").addEdge("right", "join")
    .addEdge("join", "map").addEdge("map", "draft").addEdge("draft", "verify")
    .addConditional("verify", [{ when: workflowCondition.lt("score", 1), to: "draft" }], "END")
    .setReducer("ordered", "append").setReducer("sum", "sum");
  const calls = [];
  const handle = async (name, state) => {
    calls.push(name);
    if (name === "left") return { ordered: ["left"], sum: 1 };
    if (name === "right") return { ordered: ["right"], sum: 2 };
    if (name === "map_item") { await new Promise((resolve) => setTimeout(resolve, 2)); return state.item; }
    if (name === "increment") return { score: Number(state.score ?? 0) + 0.5 };
    return {};
  };
  const initial = { items: ["a", "b", "c"], score: 0 };
  try {
    const first = await wf.runAsync(initial, handle), afterFirst = calls.length;
    const replay = await wf.runAsync(initial, handle);
    if (JSON.stringify(replay.state) !== JSON.stringify(first.state) || calls.length !== afterFirst)
      throw new Error("durable workflow replay re-executed completed callbacks");
    console.log("Connector-backed run:", first.state);
    console.log("Replay callback additions:", calls.length - afterFirst);
  } finally { wf.close(); store.close(); }
}

async function main() {
  console.log("=== ISH TypeScript Durable Workflows ===");

  const ish = new IshClient();
  try {
    // 1. Initialize Durable Workflow instance backed by Rust engine & SQLite WAL
    const workflow = new DurableWorkflow(ish, "order_fulfillment_wf");

    // Step 1: Validate customer order (Host Step)
    console.log("\n[Step 1] Validating order...");
    const order = await workflow.runHostStepAsync({ stepName: "validate_order", stepKey: "validate_order", input: { order_id: "ORD-9421", amount: 249.99 }, position: 0 }, async (input) => {
      console.log(` -> Executing validation logic for order ${input.order_id}...`);
      return { ...input, validated: true, timestamp: Date.now() };
    });
    console.log("Validation output:", order.output);

    // Step 2: Compute inventory reservation (Operation Step or Host Step)
    console.log("\n[Step 2] Reserving inventory...");
    const inventory = await workflow.runHostStepAsync({ stepName: "reserve_inventory", stepKey: "reserve_inventory", input: { sku: "SKU-PRO-42", qty: 1 }, position: 1 }, async (input) => {
      console.log(` -> Reserving ${input.qty} unit(s) of ${input.sku}...`);
      return { sku: input.sku, reserved: true, location: "warehouse-east-1" };
    });
    console.log("Inventory output:", inventory.output);

    // Step 3: Inspect steps recorded in WAL
    const steps = workflow.steps();
    console.log(`\nRecorded ${steps.length} durable steps in WAL:`);
    for (const step of steps) {
      console.log(` - ${step.step_name}: status=${step.status}, duration=${step.duration_ms?.toFixed(2)}ms`);
    }

    await runControlFlowExample(ish);

    workflow.close();
    console.log("\nDurable workflow executed and persisted successfully!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
