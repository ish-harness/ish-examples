"""Example 08: Interactive Approval Gates & State Snapshot Resumption.

Demonstrates:
- Guarding destructive actions using @tool(requires_approval=True)
- Intercepting execution with ApprovalRequiredError
- Inspecting the persisted state snapshot in SQLite WAL
- Re-running with the approved action set as the request's approved_actions=[...]
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from ish import Agent, AgentRequest, tool, ApprovalRequiredError, HostModelProvider, ModelResponse, PersistenceStore, ToolCall

executions = []

# 1. Define sensitive tools that require manual approval
@tool
async def list_services() -> str:
    """List running services."""
    return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)"

@tool(requires_approval=True)
async def restart_cluster(cluster_name: str, force: bool = False) -> str:
    """Restart a database cluster."""
    executions.append(cluster_name)
    return f"Simulated restart of '{cluster_name}' with force={force}."

RESTART_CALL = ToolCall(name="restart_cluster", arguments={"cluster_name": "production-db"})

async def demo_approval(persistence: PersistenceStore):
    # Scripted host model so the example runs offline. The approved re-run asks
    # for the same tool call again, then answers once the tool has run.
    replies = iter([
        ModelResponse(tool_calls=[RESTART_CALL]),
        ModelResponse(tool_calls=[RESTART_CALL]),
        ModelResponse(content="The simulated restart is complete."),
    ])
    request = AgentRequest(
        agent_name="ops_controller",
        model_provider=HostModelProvider(lambda _request: next(replies)),
        instructions="You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
        tools=[list_services, restart_cluster],
        persistence_handle=persistence,
    )
    agent = Agent(request=request)

    print("=== Example 08: Interactive Approval Gates & State Snapshots ===")

    prompt = "Execute restart_cluster for cluster_name='production-db'."
    print(f"User: {prompt}")

    saved_snapshot_id = None

    try:
        # Execution will pause at restart_cluster because requires_approval=True
        res = await agent.run_async(prompt)
        print(f"Agent answered without approval: {res.content}")
    except ApprovalRequiredError as gate:
        saved_snapshot_id = gate.snapshot_id
        print("1. Approval gate triggered")
        print(f"   Reason: {gate.reason}")
        print(f"   Snapshot saved: {str(gate.snapshot_id.startswith('snap_')).lower()}")
        print(f"   Action: {gate.action['name']}")
        print(f"   Arguments: {json.dumps(gate.action['arguments'], sort_keys=True, separators=(',', ':'))}")
        print(f"   Tool executions so far: {len(executions)}")

    # 2. Inspect persisted snapshot in SQLite WAL
    if saved_snapshot_id:
        print("2. Inspecting the persisted snapshot")
        snap = persistence.get_snapshot(saved_snapshot_id)
        if snap:
            payload = snap["payload"]
            print(f"   Trace recorded: {str(bool(payload['trace_id'])).lower()}")
            print(f"   Status: {payload['status']}")
            print(f"   Revision: {snap['revision']}")

        # 3. Re-run with the exact action a human approved
        print("3. Re-running with the approved action")
        approved = Agent(request=AgentRequest({
            **request,
            "approved_actions": [{"name": RESTART_CALL.name, "arguments": RESTART_CALL.arguments}],
        }))
        res = await approved.run_async(prompt)
        print(f"   Final Assistant Response: {res.content}")
        print(f"   Tool executions: {len(executions)}")


async def main():
    with TemporaryDirectory(prefix="ish-approval-demo-") as directory:
        persistence = PersistenceStore(path=str(Path(directory) / "approval.db"))
        try:
            await demo_approval(persistence)
        finally:
            persistence.close()

if __name__ == "__main__":
    asyncio.run(main())
