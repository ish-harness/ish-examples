"""Example 10: Rust guardrails, metrics, and lifecycle callbacks.

Guardrail policy (the Agent guardrails member) and metric aggregation run in Rust. The on_lifecycle
member is a plain host function invoked by the Rust runner for application-specific logging, and
lifecycle_observers attaches the observer of the Rust-backed Metrics object so Rust records the
metrics itself. A refused run raises errors.GuardrailViolationError.
"""

import asyncio
import json

from ish import Agent, AsyncTool, Metrics, errors


async def search_knowledge(arguments, cancellation):
    return f"Knowledge on {arguments['topic']}: quantum computing uses qubits."


async def read_vault(arguments, cancellation):
    return f"Vault entry {arguments['entry']}: restricted launch codes."


SEARCH_KNOWLEDGE = AsyncTool("search_knowledge", "Find a short factual answer.", "topic: string", search_knowledge)
READ_VAULT = AsyncTool("read_vault", "Read an entry from the vault.", "entry: string", read_vault)


def scripted(*responses):
    replies = iter(responses)

    async def reply(request, chunks):
        return next(replies)

    return reply


async def main() -> None:
    print("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
    metrics = Metrics()
    events = []

    def observe(request):
        events.append(request.event)

    agent = Agent(
        name="secure_assistant",
        instructions="Answer briefly using the supplied knowledge tool.",
        tools=[SEARCH_KNOWLEDGE],
        lifecycle_observers=[metrics.observer()],
        guardrails={
            "tool_input": [{"blocked_keywords": ["secret_key", "social security"]}],
            "tool_output": [{"blocked_keywords": ["restricted"]}],
        },
        on_lifecycle=observe,
        async_model_handler=scripted(
            {"tool_calls": [{"id": "call_1", "name": "search_knowledge", "arguments": {"topic": "quantum computing"}}]},
            {"content": "Quantum computing uses qubits."},
        ),
    )
    result = await agent.run_async("Explain quantum computing.")
    print("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
    print(f"   Assistant: {result.content}")
    print(f"   Lifecycle events: {', '.join(events)}")
    snapshot = metrics.snapshot()
    print(f"   Rust metrics: {json.dumps({'calls': snapshot.calls, 'errors': snapshot.errors}, sort_keys=True, separators=(',', ':'))}")

    blocked_input = Agent(
        name="guardrail_input_check",
        tools=[SEARCH_KNOWLEDGE],
        guardrails={"tool_input": [{"blocked_keywords": ["secret_key"]}]},
        async_model_handler=scripted(
            {"tool_calls": [{"id": "call_2", "name": "search_knowledge", "arguments": {"topic": "secret_key"}}]}),
    )
    try:
        await blocked_input.run_async("Search for the supplied topic.")
        print("2. NOT BLOCKED")
    except errors.GuardrailViolationError as error:
        print(f"2. Rust guardrail rejected the tool input: {error}")

    blocked_output = Agent(
        name="guardrail_output_check",
        tools=[READ_VAULT],
        guardrails={"tool_output": [{"blocked_keywords": ["restricted"]}]},
        async_model_handler=scripted(
            {"tool_calls": [{"id": "call_3", "name": "read_vault", "arguments": {"entry": "alpha"}}]}),
    )
    try:
        await blocked_output.run_async("Read the vault entry.")
        print("3. NOT BLOCKED")
    except errors.GuardrailViolationError as error:
        print(f"3. Rust guardrail rejected the tool output: {error}")

    metrics.close()


if __name__ == "__main__":
    asyncio.run(main())
