"""Example 08: Interactive Approval Gates & State Snapshot Resumption.

Demonstrates:
- Guarding destructive actions with an AsyncTool that sets requires_approval=True
- Intercepting execution with errors.ApprovalRequiredError and its details property
- Inspecting the persisted state snapshot in SQLite WAL (Persistence.snapshot)
- Re-running with the approved action as the per-run option approved_actions=[...]
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Agent, AsyncTool, Persistence, Tool, errors

executions = []


# 1. Define sensitive tools: the second one requires manual approval
async def list_services(arguments, cancellation):
    return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)"


async def restart_cluster(arguments, cancellation):
    executions.append(arguments["cluster_name"])
    return f"Simulated restart of '{arguments['cluster_name']}' with force={str(arguments.get('force', False)).lower()}."


TOOLS: list[Tool] = [
    AsyncTool("list_services", "List running services.", "", list_services),
    AsyncTool(
        "restart_cluster",
        "Restart a database cluster.",
        "cluster_name: string, force: boolean?",
        restart_cluster,
        requires_approval=True,
    ),
]

RESTART_CALL = {"id": "call_1", "name": "restart_cluster", "arguments": {"cluster_name": "production-db"}}


async def demo_approval(persistence: Persistence):
    # Scripted host model so the example runs offline. The approved re-run asks
    # for the same tool call again, then answers once the tool has run.
    replies = iter([
        {"tool_calls": [RESTART_CALL]},
        {"tool_calls": [RESTART_CALL]},
        {"content": "The simulated restart is complete."},
    ])

    async def reply(request, chunks):
        return next(replies)

    prompt = "Execute restart_cluster for cluster_name='production-db'."
    agent = Agent(
        name="ops_controller",
        instructions="You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
        tools=TOOLS,
        persistence=persistence,
        async_model_handler=reply,
    )

    print("=== Example 08: Interactive Approval Gates & State Snapshots ===")
    print(f"User: {prompt}")

    saved_snapshot_id = None
    saved_action = None

    try:
        # Execution will pause at restart_cluster because requires_approval=True
        res = await agent.run_async(prompt)
        print(f"Agent answered without approval: {res.content}")
    except errors.ApprovalRequiredError as gate:
        details = gate.details
        if details is None or details.snapshot_id is None or details.action is None:
            raise
        saved_snapshot_id = details.snapshot_id
        saved_action = details.action
        print("1. Approval gate triggered")
        print(f"   Reason: {details.reason}")
        print(f"   Snapshot saved: {str(details.snapshot_id.startswith('snap_')).lower()}")
        print(f"   Action: {details.action['name']}")
        print(f"   Arguments: {json.dumps(details.action['arguments'], sort_keys=True, separators=(',', ':'))}")
        print(f"   Tool executions so far: {len(executions)}")

    # 2. Inspect persisted snapshot in SQLite WAL
    if saved_snapshot_id:
        print("2. Inspecting the persisted snapshot")
        snap = persistence.snapshot(saved_snapshot_id)
        payload = snap.payload or {}
        print(f"   Trace recorded: {str(bool(payload['trace_id'])).lower()}")
        print(f"   Status: {payload['status']}")
        print(f"   Revision: {snap.revision}")

        # 3. Re-run with the exact action a human approved
        print("3. Re-running with the approved action")
        assert saved_action is not None
        res = await agent.run_async(prompt, approved_actions=[saved_action])
        print(f"   Final Assistant Response: {res.content}")
        print(f"   Tool executions: {len(executions)}")


async def main():
    with TemporaryDirectory(prefix="ish-approval-demo-") as directory:
        persistence = Persistence(path=str(Path(directory) / "approval.db"))
        try:
            await demo_approval(persistence)
        finally:
            persistence.close()


if __name__ == "__main__":
    asyncio.run(main())
