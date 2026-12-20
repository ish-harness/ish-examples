"""Example 02: Durable Workflows with Step Memoization and Retries.

Demonstrates:
- Multi-step durable workflows built as a Graph of plain functions (Graph.add_node) and run by Workflow.run_graph
- Automatic step memoization (completed steps are replayed from persistence)
- Replay execution without re-running completed steps
- Parallel branches, a bounded map step and a condition loop evaluated in Rust
  (Graph.add_parallel, Graph.add_branch, Graph.set_reducer)
- A second workflow that keeps its records in memory (no path)
"""
import asyncio
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Graph, Workflow

call_count = {"fetch_user": 0, "enrich_profile": 0, "generate_report": 0}


# Step functions receive the workflow state and return the next state.
def fetch_user(state, cancellation):
    call_count["fetch_user"] += 1
    return {**state, "name": "Ada Lovelace", "role": "Mathematician"}


def enrich_profile(state, cancellation):
    call_count["enrich_profile"] += 1
    return {**state, "projects": ["Analytical Engine", "First Algorithm"], "verified": True}


def generate_report(state, cancellation):
    call_count["generate_report"] += 1
    report = f"Report for {state['name']} ({state['role']}): verified={str(state['verified']).lower()}, projects={', '.join(state['projects'])}"
    return {**state, "report": report}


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


async def run_onboarding(directory: str):
    # Rust runs the steps in order, feeding each output into the next step.
    graph = Graph(entry="fetch_user")
    graph.add_node("fetch_user", fetch_user)
    graph.add_node("enrich_profile", enrich_profile)
    graph.add_node("generate_report", generate_report)
    graph.add_edge("fetch_user", "enrich_profile")
    graph.add_edge("enrich_profile", "generate_report")
    graph.add_edge("generate_report", "END")

    workflow = Workflow("wf_onboarding_ada_001", path=str(Path(directory) / "workflow.db"))
    try:
        print("PART 1: Durable onboarding pipeline with step memoization")
        run1 = await workflow.run_graph_async(graph, {"user_id": "usr_ada"})
        print(f"Run 1 report: {(run1.state or {})['report']}")
        print(f"Step invocations after run 1: {counts()}")
        run2 = await workflow.run_graph_async(graph, {"user_id": "usr_ada"})
        print(f"Run 2 report: {(run2.state or {})['report']}")
        print(f"Step invocations after replay: {counts()}")
    finally:
        workflow.close()
        graph.close()


async def run_control_flow_example():
    print("PART 2: Rust-routed fan-out, map, condition loop and replay")
    calls = []

    def step(name, fn):
        def run(state, cancellation):
            calls.append(name)
            return fn(state)
        return run

    graph = Graph(entry="start", max_steps=24)
    graph.add_node("start", step("noop", lambda state: {}))
    graph.add_node("left", step("left", lambda state: {"ordered": ["left"], "sum": 1}))
    graph.add_node("right", step("right", lambda state: {"ordered": ["right"], "sum": 2}))
    graph.add_node("join", step("noop", lambda state: {}), join=True)
    graph.add_node("map", step("map_item", lambda state: state["item"]),
                   kind="map_fan_out", items_path="items", output_key="mapped", max_concurrency=2)
    graph.add_node("draft", step("increment", lambda state: {"score": state.get("score", 0) + 0.5}), max_visits=4)
    graph.add_node("verify", step("noop", lambda state: {}))
    graph.add_parallel("start", ["left", "right"])
    graph.add_edge("left", "join")
    graph.add_edge("right", "join")
    graph.add_edge("join", "map")
    graph.add_edge("map", "draft")
    graph.add_edge("draft", "verify")
    graph.add_branch("verify", [{"when": {"op": "lt", "path": "score", "value": 1.0}, "to": "draft"}], "END")
    graph.set_reducer("ordered", "append")
    graph.set_reducer("sum", "sum")

    workflow = Workflow("wf-control-flow-example")
    initial = {"items": ["a", "b", "c"], "score": 0}
    first = await workflow.run_graph_async(graph, initial)
    calls_after_first = len(calls)
    replay = await workflow.run_graph_async(graph, initial)
    state = first.state or {}
    assert state["mapped"] == ["a", "b", "c"]
    assert state["ordered"] == ["left", "right"]
    assert state["score"] == 1
    assert replay.state == first.state and len(calls) == calls_after_first
    print("Graph run:", canonical(first.state))
    print("Replay callback additions:", len(calls) - calls_after_first)
    workflow.close()
    graph.close()


async def main():
    print("=== Example 02: Durable Workflows ===")
    with TemporaryDirectory(prefix="ish-workflow-demo-") as directory:
        await run_onboarding(directory)
    await run_control_flow_example()


if __name__ == "__main__":
    asyncio.run(main())
