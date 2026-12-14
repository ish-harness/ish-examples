/**
 * Example 08: Interactive Approval Gates & State Snapshot Resumption.
 *
 * Demonstrates:
 * - Guarding destructive actions with a tool marked requires_approval
 * - Intercepting execution with ApprovalRequiredError
 * - Inspecting the persisted state snapshot in SQLite WAL
 * - Re-running with the approved action set as the request's approved_actions
 */
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, ApprovalRequiredError, HostModelProvider, IshClient, PersistenceStore, tool } from "ish-harness";
import { canonical, scriptedResponses } from "./helpers.mjs";

const executions = [];

// 1. Define sensitive tools that require manual approval
const listServices = tool(async () => "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)", {
  name: "list_services",
  description: "List running services.",
  parameters: { type: "object", properties: {} },
});

const restartCluster = tool(
  async ({ cluster_name, force = false }) => {
    executions.push(cluster_name);
    return `Simulated restart of '${cluster_name}' with force=${force ? "True" : "False"}.`;
  },
  {
    name: "restart_cluster",
    description: "Restart a database cluster.",
    parameters: {
      type: "object",
      properties: { cluster_name: { type: "string" }, force: { type: "boolean" } },
      required: ["cluster_name"],
    },
    requires_approval: true,
  },
);

const RESTART_CALL = { id: "call_1", name: "restart_cluster", arguments: { cluster_name: "production-db" } };

async function demoApproval(ish, persistence) {
  // Scripted host model so the example runs offline. The approved re-run asks
  // for the same tool call again, then answers once the tool has run.
  const request = {
    agent_name: "ops_controller",
    model_provider: new HostModelProvider(scriptedResponses(
      { tool_calls: [RESTART_CALL] },
      { tool_calls: [RESTART_CALL] },
      { content: "The simulated restart is complete." },
    )),
    instructions: "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
    tools: [listServices, restartCluster],
    persistence_handle: persistence.handle,
  };
  const agent = new Agent(ish, request);

  console.log("=== Example 08: Interactive Approval Gates & State Snapshots ===");
  const prompt = "Execute restart_cluster for cluster_name='production-db'.";
  console.log(`User: ${prompt}`);

  let savedSnapshotId;
  try {
    // Execution will pause at restart_cluster because requires_approval is set
    const res = await agent.runAsync(prompt);
    console.log(`Agent answered without approval: ${res.content}`);
  } catch (gate) {
    if (!(gate instanceof ApprovalRequiredError)) throw gate;
    savedSnapshotId = gate.snapshotId;
    console.log("1. Approval gate triggered");
    console.log(`   Reason: ${gate.reason}`);
    console.log(`   Snapshot saved: ${gate.snapshotId.startsWith("snap_")}`);
    console.log(`   Action: ${gate.action.name}`);
    console.log(`   Arguments: ${canonical(gate.action.arguments)}`);
    console.log(`   Tool executions so far: ${executions.length}`);
  }

  // 2. Inspect persisted snapshot in SQLite WAL
  if (savedSnapshotId) {
    console.log("2. Inspecting the persisted snapshot");
    const snap = persistence.getSnapshot({ snapshotId: savedSnapshotId });
    if (snap) {
      console.log(`   Trace recorded: ${Boolean(snap.payload.trace_id)}`);
      console.log(`   Status: ${snap.payload.status}`);
      console.log(`   Revision: ${snap.revision}`);
    }

    // 3. Re-run with the exact action a human approved
    console.log("3. Re-running with the approved action");
    const approved = new Agent(ish, {
      ...request,
      approved_actions: [{ name: RESTART_CALL.name, arguments: RESTART_CALL.arguments }],
    });
    const res = await approved.runAsync(prompt);
    console.log(`   Final Assistant Response: ${res.content}`);
    console.log(`   Tool executions: ${executions.length}`);
  }
}

async function main() {
  const ish = new IshClient();
  const directory = mkdtempSync(join(tmpdir(), "ish-approval-demo-"));
  const persistence = new PersistenceStore(ish, { path: join(directory, "approval.db") });
  try {
    await demoApproval(ish, persistence);
  } finally {
    persistence.close();
    rmSync(directory, { recursive: true, force: true });
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
