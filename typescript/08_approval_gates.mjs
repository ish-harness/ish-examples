/**
 * Example 08: Interactive Approval Gates & State Snapshot Resumption.
 *
 * Demonstrates:
 * - Guarding destructive actions with a host tool descriptor that sets requires_approval=true
 * - Intercepting execution with ApprovalRequiredError
 * - Inspecting the persisted state snapshot in SQLite WAL
 * - Re-running with the approved action set as the request's approved_actions=[...]
 */
import assert from "node:assert";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ApprovalRequiredError, IshClient, ModelHandler, PersistenceStore, ToolHandler } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

const executions = [];

// 1. Define sensitive tools: the second one requires manual approval
const listServices = async () => "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)";

const restartCluster = async (name, args) => {
  executions.push(args.cluster_name);
  return `Simulated restart of '${args.cluster_name}' with force=${String(args.force ?? false)}.`;
};

const TOOLS = [
  {
    descriptor: {
      name: "list_services",
      description: "List running services.",
      parameters: { type: "object", properties: {} },
    },
    handler: ToolHandler.asynchronous(listServices),
  },
  {
    descriptor: {
      name: "restart_cluster",
      description: "Restart a database cluster.",
      parameters: {
        type: "object",
        properties: { cluster_name: { type: "string" }, force: { type: "boolean" } },
        required: ["cluster_name"],
      },
      requires_approval: true,
    },
    handler: ToolHandler.asynchronous(restartCluster),
  },
];

const RESTART_CALL = { id: "call_1", name: "restart_cluster", arguments: { cluster_name: "production-db" } };

async function demoApproval(client, persistence) {
  // Scripted host model so the example runs offline. The approved re-run asks
  // for the same tool call again, then answers once the tool has run.
  const replies = [
    { tool_calls: [RESTART_CALL] },
    { tool_calls: [RESTART_CALL] },
    { content: "The simulated restart is complete." },
  ];

  const prompt = "Execute restart_cluster for cluster_name='production-db'.";
  const request = {
    agent_name: "ops_controller",
    system_prompt: "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
    user_prompt: prompt,
    persistence_handle: persistence.handleId(),
  };
  const handlers = { tools: TOOLS, model: ModelHandler.asynchronous(async () => nextReply(replies)) };

  console.log("=== Example 08: Interactive Approval Gates & State Snapshots ===");
  console.log(`User: ${prompt}`);

  let savedSnapshotId = null;
  let savedAction = null;

  try {
    // Execution will pause at restart_cluster because requires_approval=true
    const res = await client.agentRunAsync(request, handlers);
    console.log(`Agent answered without approval: ${res.content}`);
  } catch (gate) {
    if (!(gate instanceof ApprovalRequiredError)) throw gate;
    const details = gate.typedDetails();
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
    const snap = await persistence.getSnapshotAsync({ snapshot_id: savedSnapshotId });
    console.log(`   Trace recorded: ${String(Boolean(snap.payload.trace_id))}`);
    console.log(`   Status: ${snap.payload.status}`);
    console.log(`   Revision: ${snap.revision}`);

    // 3. Re-run with the exact action a human approved
    console.log("3. Re-running with the approved action");
    const approved = {
      agent_name: "ops_controller",
      system_prompt: request.system_prompt,
      user_prompt: prompt,
      persistence_handle: persistence.handleId(),
      approved_actions: [savedAction],
    };
    const res = await client.agentRunAsync(approved, handlers);
    console.log(`   Final Assistant Response: ${res.content}`);
    console.log(`   Tool executions: ${executions.length}`);
  }
}

async function main() {
  const client = await IshClient.openAsync({});
  try {
    const directory = mkdtempSync(join(tmpdir(), "ish-approval-demo-"));
    try {
      const persistence = await PersistenceStore.createAsync(client, { path: join(directory, "approval.db") });
      try {
        await demoApproval(client, persistence);
      } finally {
        await persistence.closeAsync();
      }
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  } finally {
    await client.closeAsync();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
