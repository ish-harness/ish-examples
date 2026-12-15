"""Example 08: Interactive Approval Gates & State Snapshot Resumption.

Demonstrates:
- Guarding destructive actions with a host tool descriptor that sets requires_approval=True
- Intercepting execution with ApprovalRequiredError
- Inspecting the persisted state snapshot in SQLite WAL
- Re-running with the approved action set as the request's approved_actions=[...]
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ApprovalRequiredError,
    ClientOptions,
    HostTool,
    IshClient,
    ModelHandler,
    ModelResponse,
    PersistenceCreateRequest,
    PersistenceSnapshotGetRequest,
    PersistenceStore,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)

executions = []


# 1. Define sensitive tools: the second one requires manual approval
async def list_services(name, arguments, cancellation):
    return "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)"


async def restart_cluster(name, arguments, cancellation):
    executions.append(arguments["cluster_name"])
    return f"Simulated restart of '{arguments['cluster_name']}' with force={str(arguments.get('force', False)).lower()}."


TOOLS = [
    HostTool(
        descriptor=ToolDescriptor(
            name="list_services",
            description="List running services.",
            parameters={"type": "object", "properties": {}},
        ),
        handler=ToolHandler.asynchronous(list_services),
    ),
    HostTool(
        descriptor=ToolDescriptor(
            name="restart_cluster",
            description="Restart a database cluster.",
            parameters={
                "type": "object",
                "properties": {"cluster_name": {"type": "string"}, "force": {"type": "boolean"}},
                "required": ["cluster_name"],
            },
            requires_approval=True,
        ),
        handler=ToolHandler.asynchronous(restart_cluster),
    ),
]

RESTART_CALL = ToolCall(id="call_1", name="restart_cluster", arguments={"cluster_name": "production-db"})


async def demo_approval(client: IshClient, persistence: PersistenceStore):
    # Scripted host model so the example runs offline. The approved re-run asks
    # for the same tool call again, then answers once the tool has run.
    replies = iter([
        ModelResponse(tool_calls=[RESTART_CALL]),
        ModelResponse(tool_calls=[RESTART_CALL]),
        ModelResponse(content="The simulated restart is complete."),
    ])

    async def reply(request, chunks, cancellation):
        return next(replies)

    prompt = "Execute restart_cluster for cluster_name='production-db'."
    request = AgentRunRequest(
        agent_name="ops_controller",
        system_prompt="You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
        user_prompt=prompt,
        persistence_handle=persistence.handle_id(),
    )
    handlers = AgentHandlers(tools=TOOLS, model=ModelHandler.asynchronous(reply))

    print("=== Example 08: Interactive Approval Gates & State Snapshots ===")
    print(f"User: {prompt}")

    saved_snapshot_id = None
    saved_action = None

    try:
        # Execution will pause at restart_cluster because requires_approval=True
        res = await client.agent_run_async(request, handlers)
        print(f"Agent answered without approval: {res.content}")
    except ApprovalRequiredError as gate:
        details = gate.typed_details()
        assert details is not None and details.snapshot_id is not None and details.action is not None
        saved_snapshot_id = details.snapshot_id
        saved_action = details.action
        print("1. Approval gate triggered")
        print(f"   Reason: {details.reason}")
        print(f"   Snapshot saved: {str(details.snapshot_id.startswith('snap_')).lower()}")
        print(f"   Action: {details.action.name}")
        print(f"   Arguments: {json.dumps(details.action.arguments, sort_keys=True, separators=(',', ':'))}")
        print(f"   Tool executions so far: {len(executions)}")

    # 2. Inspect persisted snapshot in SQLite WAL
    if saved_snapshot_id:
        print("2. Inspecting the persisted snapshot")
        snap = await persistence.get_snapshot_async(PersistenceSnapshotGetRequest(snapshot_id=saved_snapshot_id))
        payload = snap.payload or {}
        print(f"   Trace recorded: {str(bool(payload['trace_id'])).lower()}")
        print(f"   Status: {payload['status']}")
        print(f"   Revision: {snap.revision}")

        # 3. Re-run with the exact action a human approved
        print("3. Re-running with the approved action")
        approved = AgentRunRequest(
            agent_name="ops_controller",
            system_prompt=request.system_prompt,
            user_prompt=prompt,
            persistence_handle=persistence.handle_id(),
            approved_actions=[saved_action] if saved_action else None,
        )
        res = await client.agent_run_async(approved, handlers)
        print(f"   Final Assistant Response: {res.content}")
        print(f"   Tool executions: {len(executions)}")


async def main():
    client = await IshClient.open_async(ClientOptions())
    try:
        with TemporaryDirectory(prefix="ish-approval-demo-") as directory:
            persistence = await PersistenceStore.create_async(
                client, PersistenceCreateRequest(path=str(Path(directory) / "approval.db")))
            try:
                await demo_approval(client, persistence)
            finally:
                await persistence.close_async()
    finally:
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
