"""Example 02: Durable Workflows with Step Memoization and Retries.

Demonstrates:
- Multi-step durable workflows using the DurableWorkflow graph builder
- Automatic step memoization (cached step execution from SQLite WAL)
- Replay execution without re-running completed steps
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Lock
from ish import Condition, DurableWorkflow, IshClient, PersistenceStore, WorkflowStepOptions

# Define durable workflow steps
call_count = {"fetch_user": 0, "enrich_profile": 0, "generate_report": 0}

# Step callbacks receive the workflow state dict and return the next state.
async def fetch_user(state: dict) -> dict:
    call_count["fetch_user"] += 1
    return {**state, "name": "Ada Lovelace", "role": "Mathematician"}

async def enrich_profile(state: dict) -> dict:
    call_count["enrich_profile"] += 1
    return {**state, "projects": ["Analytical Engine", "First Algorithm"], "verified": True}

async def generate_report(state: dict) -> dict:
    call_count["generate_report"] += 1
    report = f"Report for {state['name']} ({state['role']}): verified={str(state['verified']).lower()}, projects={', '.join(state['projects'])}"
    return {**state, "report": report}

class MemoryConnector:
    """Example host storage adapter; Rust retains WAL and workflow semantics."""
    def __init__(self):
        self.rows = {}
        self.lock = Lock()

    def get(self, collection, key):
        with self.lock:
            row = self.rows.get((collection, key))
            return dict(row) if row is not None else None

    def put(self, collection, key, record):
        with self.lock:
            self.rows[(collection, key)] = dict(record)

    def put_if(self, collection, key, record, expected_revision):
        with self.lock:
            current = self.rows.get((collection, key))
            revision = current.get("revision") if current else None
            if revision != expected_revision:
                return False
            self.rows[(collection, key)] = dict(record)
            return True

    def query(self, collection, filters, order_by, descending, limit):
        with self.lock:
            rows = [dict(row) for (name, _), row in self.rows.items()
                    if name == collection and all(row.get(k) == v for k, v in filters.items())]
        if order_by:
            rows.sort(key=lambda row: (row.get(order_by) is None, row.get(order_by)), reverse=descending)
        return rows[:limit] if limit is not None else rows

    def delete(self, collection, key):
        with self.lock:
            return self.rows.pop((collection, key), None) is not None


async def run_control_flow_example():
    print("PART 2: Rust-routed fan-out, map, condition loop and connector replay")
    store = IshClient().open_storage_connector(MemoryConnector(), mode="Memory")
    calls = []

    def step(name, fn):
        async def run(state):
            calls.append(name)
            return await fn(state)
        return run

    async def noop(state): return {}
    async def left(state): return {"ordered": ["left"], "sum": 1}
    async def right(state): return {"ordered": ["right"], "sum": 2}
    async def map_item(state):
        await asyncio.sleep(0.002)
        return state["item"]
    async def increment(state): return {"score": state.get("score", 0) + 0.5}

    workflow = (DurableWorkflow("wf-control-flow-example", persistence=store)
        .entry("start")
        .max_steps(24)
        .add_step("start", step("noop", noop))
        .add_step("left", step("left", left))
        .add_step("right", step("right", right))
        .add_join_step("join", step("noop", noop))
        .add_map_step("map", step("map_item", map_item), "items", "mapped", max_concurrency=2)
        .add_step("draft", step("increment", increment), WorkflowStepOptions(max_visits=4))
        .add_step("verify", step("noop", noop))
        .add_parallel("start", "left", "right")
        .add_edge("left", "join").add_edge("right", "join")
        .add_edge("join", "map").add_edge("map", "draft").add_edge("draft", "verify")
        .add_conditional("verify", [{"when": Condition.lt("score", 1.0), "to": "draft"}], "END")
        .set_reducer("ordered", "append").set_reducer("sum", "sum"))

    initial = {"items": ["a", "b", "c"], "score": 0}
    first = await workflow.run_async(initial)
    calls_after_first = len(calls)
    replay = await workflow.run_async(initial)
    assert first["state"]["mapped"] == ["a", "b", "c"]
    assert first["state"]["ordered"] == ["left", "right"]
    assert first["state"]["score"] == 1
    assert replay["state"] == first["state"] and len(calls) == calls_after_first
    print("Connector-backed run:", canonical(first["state"]))
    print("Replay callback additions:", len(calls) - calls_after_first)
    workflow.close()
    store.close()

async def run_onboarding(persistence: PersistenceStore):
    # Rust runs the steps in order, feeding each output into the next step.
    workflow_id = "wf_onboarding_ada_001"
    onboarding_pipeline = (
        DurableWorkflow(workflow_id, persistence=persistence)
        .entry("fetch_user")
        .add_step("fetch_user", fetch_user)
        .add_step("enrich_profile", enrich_profile)
        .add_step("generate_report", generate_report)
        .add_edge("fetch_user", "enrich_profile")
        .add_edge("enrich_profile", "generate_report")
        .add_edge("generate_report", "END")
    )

    print("PART 1: Durable onboarding pipeline with step memoization")
    result_run1 = (await onboarding_pipeline.run_async({"user_id": "usr_ada"}))["state"]
    print(f"Run 1 report: {result_run1['report']}")
    print(f"Step invocations after run 1: {counts()}")
    result_run2 = (await onboarding_pipeline.run_async({"user_id": "usr_ada"}))["state"]
    print(f"Run 2 report: {result_run2['report']}")
    print(f"Step invocations after replay: {counts()}")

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

async def main():
    print("=== Example 02: Durable Workflows ===")
    with TemporaryDirectory(prefix="ish-workflow-demo-") as directory:
        persistence = PersistenceStore(path=str(Path(directory) / "workflow.db"))
        try:
            await run_onboarding(persistence)
        finally:
            persistence.close()

    await run_control_flow_example()

if __name__ == "__main__":
    asyncio.run(main())
