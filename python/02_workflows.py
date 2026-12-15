"""Example 02: Durable Workflows with Step Memoization and Retries.

Demonstrates:
- Multi-step durable workflows built with WorkflowGraphBuilder and run by DurableWorkflow.run_graph
- Automatic step memoization (completed steps are replayed from persistence)
- Replay execution without re-running completed steps
- Parallel branches, a bounded map step and a condition loop evaluated in Rust
- A host storage connector that keeps the workflow records in memory
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Lock

from ish import (
    ClientOptions,
    DurableWorkflow,
    DurableWorkflowOptions,
    GraphNode,
    IshClient,
    PersistenceCreateRequest,
    PersistenceOpenConnectorRequest,
    StorageDelete,
    StorageGet,
    StorageHandler,
    StoragePut,
    StoragePutIf,
    StorageQuery,
    ToolHandler,
    WorkflowGraphAddConditionalRequest,
    WorkflowGraphAddEdgeRequest,
    WorkflowGraphAddNodeRequest,
    WorkflowGraphAddParallelRequest,
    WorkflowGraphBuildRequest,
    WorkflowGraphBuilder,
    WorkflowGraphCreateRequest,
    WorkflowGraphRunRequest,
    WorkflowGraphSetReducerRequest,
    CompareOperator,
    ConditionalBranch,
    ConditionCompare,
    NodeKind,
    StateReducer,
    WalMode,
)

call_count = {"fetch_user": 0, "enrich_profile": 0, "generate_report": 0}


# Step handlers receive the step name and the workflow state and return the next state.
async def fetch_user(name, state, cancellation):
    call_count["fetch_user"] += 1
    return {**state, "name": "Ada Lovelace", "role": "Mathematician"}


async def enrich_profile(name, state, cancellation):
    call_count["enrich_profile"] += 1
    return {**state, "projects": ["Analytical Engine", "First Algorithm"], "verified": True}


async def generate_report(name, state, cancellation):
    call_count["generate_report"] += 1
    report = f"Report for {state['name']} ({state['role']}): verified={str(state['verified']).lower()}, projects={', '.join(state['projects'])}"
    return {**state, "report": report}


class MemoryConnector:
    """Example host storage adapter; Rust retains WAL and workflow semantics."""

    def __init__(self):
        self.rows = {}
        self.lock = Lock()

    def handle(self, request, cancellation):
        with self.lock:
            match request:
                case StorageGet():
                    return self.rows.get((request.collection, request.key))
                case StoragePut():
                    self.rows[(request.collection, request.key)] = request.record
                    return None
                case StoragePutIf():
                    current = self.rows.get((request.collection, request.key))
                    revision = current.revision if current else None
                    if revision != request.expected_revision:
                        return False
                    self.rows[(request.collection, request.key)] = request.record
                    return True
                case StorageQuery():
                    rows = [row for (name, _), row in self.rows.items()
                            if name == request.collection and all(fields(row).get(k) == v for k, v in (request.filters or {}).items())]
                    if request.order_by:
                        order_by = request.order_by
                        rows.sort(key=lambda row: (fields(row).get(order_by) is None, fields(row).get(order_by) or 0),
                                  reverse=bool(request.descending))
                    return rows[:request.limit] if request.limit is not None else rows
                case StorageDelete():
                    return self.rows.pop((request.collection, request.key), None) is not None
        raise ValueError(f"unsupported storage request: {request!r}")


def fields(record):
    """The record's members by name: its revision plus the members Rust does not model."""
    return {"revision": record.revision, **record.extra}


def add_step(builder, node_id, **options):
    builder.add_node(WorkflowGraphAddNodeRequest(
        node=GraphNode(id=node_id, kind=NodeKind(NodeKind.STEP), handler=node_id, **options)))


def add_edge(builder, source, target):
    builder.add_edge(WorkflowGraphAddEdgeRequest(from_=source, to=target))


def counts() -> str:
    return " ".join(f"{name}={count}" for name, count in call_count.items())


def canonical(value) -> str:
    """Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints."""
    def normalize(item):
        if isinstance(item, dict):
            return {key: normalize(item[key]) for key in sorted(item)}
        if isinstance(item, list):
            return [normalize(entry) for entry in item]
        if isinstance(item, float) and item.is_integer():
            return int(item)
        return item
    return json.dumps(normalize(value), sort_keys=True, separators=(",", ":"), ensure_ascii=False)


async def run_onboarding(client: IshClient, directory: str):
    # Rust runs the steps in order, feeding each output into the next step.
    builder = await asyncio.to_thread(
        WorkflowGraphBuilder.create, client, WorkflowGraphCreateRequest(entry="fetch_user"))
    for step in ("fetch_user", "enrich_profile", "generate_report"):
        add_step(builder, step)
    add_edge(builder, "fetch_user", "enrich_profile")
    add_edge(builder, "enrich_profile", "generate_report")
    add_edge(builder, "generate_report", "END")
    graph = builder.build(WorkflowGraphBuildRequest()).graph
    builder.close()

    workflow = await DurableWorkflow.create_async(
        client,
        PersistenceCreateRequest(path=str(Path(directory) / "workflow.db")),
        DurableWorkflowOptions(workflow_id="wf_onboarding_ada_001"),
    )
    handlers = {
        "fetch_user": ToolHandler.asynchronous(fetch_user),
        "enrich_profile": ToolHandler.asynchronous(enrich_profile),
        "generate_report": ToolHandler.asynchronous(generate_report),
    }
    try:
        print("PART 1: Durable onboarding pipeline with step memoization")
        run1 = await workflow.run_graph_async(
            WorkflowGraphRunRequest(graph=graph, initial_state={"user_id": "usr_ada"}), handlers)
        print(f"Run 1 report: {(run1.state or {})['report']}")
        print(f"Step invocations after run 1: {counts()}")
        run2 = await workflow.run_graph_async(
            WorkflowGraphRunRequest(graph=graph, initial_state={"user_id": "usr_ada"}), handlers)
        print(f"Run 2 report: {(run2.state or {})['report']}")
        print(f"Step invocations after replay: {counts()}")
    finally:
        await workflow.close_async()


async def run_control_flow_example(client: IshClient):
    print("PART 2: Rust-routed fan-out, map, condition loop and connector replay")
    connector = MemoryConnector()
    store = await client.open_persistence_connector_async(
        PersistenceOpenConnectorRequest(mode=WalMode(WalMode.MEMORY)), StorageHandler.blocking(connector.handle))
    calls = []

    def step(name, fn):
        def run(_name, state, cancellation):
            calls.append(name)
            return fn(state)
        return ToolHandler.blocking(run)

    handlers = {
        "start": step("noop", lambda state: {}),
        "left": step("left", lambda state: {"ordered": ["left"], "sum": 1}),
        "right": step("right", lambda state: {"ordered": ["right"], "sum": 2}),
        "join": step("noop", lambda state: {}),
        "map": step("map_item", lambda state: state["item"]),
        "draft": step("increment", lambda state: {"score": state.get("score", 0) + 0.5}),
        "verify": step("noop", lambda state: {}),
    }

    builder = WorkflowGraphBuilder.create(
        client, WorkflowGraphCreateRequest(entry="start", max_steps=24))
    add_step(builder, "start")
    add_step(builder, "left")
    add_step(builder, "right")
    add_step(builder, "join", join=True)
    builder.add_node(WorkflowGraphAddNodeRequest(node=GraphNode(
        id="map", kind=NodeKind(NodeKind.MAP_FAN_OUT), handler="map", items_path="items", output_key="mapped", max_concurrency=2)))
    add_step(builder, "draft", max_visits=4)
    add_step(builder, "verify")
    builder.add_parallel(WorkflowGraphAddParallelRequest(from_="start", targets=["left", "right"]))
    add_edge(builder, "left", "join")
    add_edge(builder, "right", "join")
    add_edge(builder, "join", "map")
    add_edge(builder, "map", "draft")
    add_edge(builder, "draft", "verify")
    builder.add_conditional(WorkflowGraphAddConditionalRequest(
        from_="verify",
        branches=[ConditionalBranch(when=ConditionCompare(op=CompareOperator(CompareOperator.LT), path="score", value=1.0), to="draft")],
        default="END",
    ))
    builder.set_reducer(WorkflowGraphSetReducerRequest(field="ordered", reducer=StateReducer(StateReducer.APPEND)))
    builder.set_reducer(WorkflowGraphSetReducerRequest(field="sum", reducer=StateReducer(StateReducer.SUM)))
    graph = builder.build(WorkflowGraphBuildRequest()).graph
    builder.close()

    workflow = DurableWorkflow.borrow(
        client, store.handle_id(), DurableWorkflowOptions(workflow_id="wf-control-flow-example"))
    initial = {"items": ["a", "b", "c"], "score": 0}
    request = WorkflowGraphRunRequest(graph=graph, initial_state=initial)
    first = await workflow.run_graph_async(request, handlers)
    calls_after_first = len(calls)
    replay = await workflow.run_graph_async(request, handlers)
    state = first.state or {}
    assert state["mapped"] == ["a", "b", "c"]
    assert state["ordered"] == ["left", "right"]
    assert state["score"] == 1
    assert replay.state == first.state and len(calls) == calls_after_first
    print("Connector-backed run:", canonical(first.state))
    print("Replay callback additions:", len(calls) - calls_after_first)
    store.close()


async def main():
    print("=== Example 02: Durable Workflows ===")
    client = await IshClient.open_async(ClientOptions())
    try:
        with TemporaryDirectory(prefix="ish-workflow-demo-") as directory:
            await run_onboarding(client, directory)
        await run_control_flow_example(client)
    finally:
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
