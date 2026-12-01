"""Example 02: Durable Workflows with Step Memoization and Retries.

Demonstrates:
- Multi-step durable workflows using @workflow and @step
- Automatic step memoization (cached step execution from SQLite WAL)
- Automatic retry on transient failures with exponential backoff
- Replay execution without re-running completed steps
"""
import asyncio
import os
from threading import Lock
from ish import workflow, step, SQLiteLogger, ConnectorPersistence, DurableWorkflow, Condition

# Define durable workflow steps
call_count = {"fetch_user": 0, "enrich_profile": 0, "generate_report": 0}

@step(retries=3, backoff_seconds=0.1)
async def fetch_user(user_id: str) -> dict:
    call_count["fetch_user"] += 1
    print(f"  [Step 1] Executing fetch_user({user_id}) -> invocation #{call_count['fetch_user']}")
    return {"user_id": user_id, "name": "Ada Lovelace", "role": "Mathematician"}

@step(retries=2, backoff_seconds=0.1)
async def enrich_profile(user: dict) -> dict:
    call_count["enrich_profile"] += 1
    print(f"  [Step 2] Executing enrich_profile({user['user_id']}) -> invocation #{call_count['enrich_profile']}")
    return {**user, "projects": ["Analytical Engine", "First Algorithm"], "verified": True}

@step
async def generate_report(profile: dict) -> str:
    call_count["generate_report"] += 1
    print(f"  [Step 3] Executing generate_report({profile['user_id']}) -> invocation #{call_count['generate_report']}")
    return f"Report for {profile['name']} ({profile['role']}): Verified {profile['verified']} on projects {profile['projects']}."

# Compose steps into a durable workflow with custom SQLite persistence
persistence = SQLiteLogger(db_path="workflow_demo.db")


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
    print("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===")
    store = ConnectorPersistence(MemoryConnector(), wal_mode="Memory")
    workflow = (DurableWorkflow(workflow_id="wf-control-flow-example", persistence=store, entry="start")
        .max_steps(24)
        .add_step("start", "noop")
        .add_step("left", "left")
        .add_step("right", "right")
        .add_join_step("join", "noop")
        .add_map_step("map", "map_item", "items", "mapped", max_concurrency=2)
        .add_step("draft", "increment", max_visits=4)
        .add_step("verify", "noop")
        .add_parallel("start", "left", "right")
        .add_edge("left", "join").add_edge("right", "join")
        .add_edge("join", "map").add_edge("map", "draft").add_edge("draft", "verify")
        .add_conditional("verify", [{"when": Condition.lt("score", 1.0), "to": "draft"}], "END")
        .set_reducer("ordered", "append").set_reducer("sum", "sum"))
    calls = []

    async def handle(name, state):
        calls.append(name)
        if name == "left": return {"ordered": ["left"], "sum": 1}
        if name == "right": return {"ordered": ["right"], "sum": 2}
        if name == "map_item":
            await asyncio.sleep(0.002)
            return state["item"]
        if name == "increment": return {"score": state.get("score", 0) + 0.5}
        return {}

    initial = {"items": ["a", "b", "c"], "score": 0}
    first = await workflow.run(initial, handler=handle)
    calls_after_first = len(calls)
    replay = await workflow.run(initial, handler=handle)
    assert first["state"]["mapped"] == ["a", "b", "c"]
    assert first["state"]["ordered"] == ["left", "right"]
    assert first["state"]["score"] == 1
    assert replay["state"] == first["state"] and len(calls) == calls_after_first
    print("Connector-backed run:", first["state"])
    print("Replay callback additions:", len(calls) - calls_after_first)
    await workflow.close()
    await store.close()

@workflow(name="user_onboarding_pipeline", persistence=persistence)
async def onboarding_pipeline(user_id: str) -> str:
    user = await fetch_user(user_id)
    profile = await enrich_profile(user)
    report = await generate_report(profile)
    return report

async def main():
    db_path = "workflow_demo.db"
    if os.path.exists(db_path):
        os.remove(db_path)

    workflow_id = "wf_onboarding_ada_001"
    print("=" * 70)
    print("RUN 1: Initial execution (all steps execute and persist snapshots)")
    print("=" * 70)
    result_run1 = await onboarding_pipeline.run(
        "usr_ada",
        workflow_id=workflow_id,
    )
    print(f"\nResult Run 1:\n{result_run1}\n")
    print(f"Step Invocations: {call_count}\n")

    print("=" * 70)
    print("RUN 2: Replay execution (all steps are memoized and loaded from WAL)")
    print("=" * 70)
    result_run2 = await onboarding_pipeline.run(
        "usr_ada",
        workflow_id=workflow_id,
    )
    print(f"\nResult Run 2 (Replayed):\n{result_run2}\n")
    print(f"Step Invocations after replay (Notice NO new step runs!): {call_count}")

    await run_control_flow_example()

    if os.path.exists(db_path):
        os.remove(db_path)
    if os.path.exists(f"{db_path}-wal"):
        os.remove(f"{db_path}-wal")
    if os.path.exists(f"{db_path}-shm"):
        os.remove(f"{db_path}-shm")

if __name__ == "__main__":
    asyncio.run(main())
