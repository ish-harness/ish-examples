/**
 * Example 08: Interactive Approval Gates & State Snapshot Resumption.
 *
 * Demonstrates:
 * - Guarding destructive actions with a Tool that sets requires_approval: true
 * - Intercepting execution with errors.ApprovalRequiredError (its details property)
 * - Inspecting the persisted state snapshot in SQLite WAL (Persistence.snapshot)
 * - Re-running with the approved action as the per-run override approved_actions: [...]
 */
import assert from "node:assert";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, AsyncTool, Persistence, errors } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

const executions = [];

// 1. Define sensitive tools: the second one requires manual approval
const listServices = async () => "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)";

const restartCluster = async (/** @type {any} */ args) => {
  executions.push(args.cluster_name);
  return `Simulated restart of '${args.cluster_name}' with force=${String(args.force ?? false)}.`;
};

const TOOLS = [
  new AsyncTool("list_services", "List running services.", "", listServices),
  new AsyncTool("restart_cluster", "Restart a database cluster.", "cluster_name: string, force: boolean?", restartCluster, {
    requires_approval: true,
  }),
];

const RESTART_CALL = { id: "call_1", name: "restart_cluster", arguments: { cluster_name: "production-db" } };

async function demoApproval(persistence) {
  // Scripted host model so the example runs offline. The approved re-run asks
  // for the same tool call again, then answers once the tool has run.
  const replies = [
    { tool_calls: [RESTART_CALL] },
    { tool_calls: [RESTART_CALL] },
    { content: "The simulated restart is complete." },
  ];

  const prompt = "Execute restart_cluster for cluster_name='production-db'.";
  const agent = new Agent({
    name: "ops_controller",
    instructions: "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
    tools: TOOLS,
    persistence,
    async_model_handler: async () => nextReply(replies),
  });

  console.log("=== Example 08: Interactive Approval Gates & State Snapshots ===");
  console.log(`User: ${prompt}`);

  let savedSnapshotId = null;
  let savedAction = null;

  try {
    // Execution will pause at restart_cluster because requires_approval is set
    const res = await agent.runAsync(prompt);
    console.log(`Agent answered without approval: ${res.content}`);
  } catch (gate) {
    if (!(gate instanceof errors.ApprovalRequiredError)) throw gate;
    const details = gate.details;
    assert(details?.snapshot_id !== undefined && details.action !== undefined);
    savedSnapshotId = details.snapshot_id;
    savedAction = details.action;
    console.log("1. Approval gate triggered");
    console.log(`   Reason: ${details.reason}`);
    console.log(`   Snapshot saved: ${String(details.snapshot_id.startsWith("snap_"))}`);
    console.log(`   Action: ${details.action.name}`);
    console.log(`   Arguments: ${canonical(details.action.arguments)}`);
    console.log(`   Tool executions so far: ${executions.length}`);
  }

  // 2. Inspect persisted snapshot in SQLite WAL
  if (savedSnapshotId) {
    console.log("2. Inspecting the persisted snapshot");
    const snap = await persistence.snapshotAsync(savedSnapshotId);
    console.log(`   Trace recorded: ${String(Boolean(snap.payload.trace_id))}`);
    console.log(`   Status: ${snap.payload.status}`);
    console.log(`   Revision: ${snap.revision}`);

    // 3. Re-run with the exact action a human approved
    console.log("3. Re-running with the approved action");
    const res = await agent.runAsync(prompt, { approved_actions: [/** @type {any} */ (savedAction)] });
    console.log(`   Final Assistant Response: ${res.content}`);
    console.log(`   Tool executions: ${executions.length}`);
  }
}

async function main() {
  const directory = mkdtempSync(join(tmpdir(), "ish-approval-demo-"));
  try {
    const persistence = new Persistence({ path: join(directory, "approval.db") });
    try {
      await demoApproval(persistence);
    } finally {
      await persistence.closeAsync();
    }
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
