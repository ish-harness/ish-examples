"""Example 10: Rust guardrails, metrics, and lifecycle callbacks.

Guardrail policy and metric aggregation run in Rust. ``lifecycle`` is a host
callback invoked by the Rust runner for application-specific logging, and
``lifecycle_observers`` attaches the Rust-backed MetricsInterceptor so Rust
records the metrics itself.
"""

import asyncio
import json

from ish import (
    Agent,
    AgentRequest,
    GuardrailViolationError,
    HostModelProvider,
    MetricsInterceptor,
    ModelResponse,
    ToolCall,
    tool,
)


@tool(name="search_knowledge", description="Find a short factual answer.")
async def search_knowledge(topic: str) -> str:
    return f"Knowledge on {topic}: quantum computing uses qubits."


@tool(name="read_vault", description="Read an entry from the vault.")
async def read_vault(entry: str) -> str:
    return f"Vault entry {entry}: restricted launch codes."


def scripted(*responses: ModelResponse) -> HostModelProvider:
    replies = iter(responses)
    return HostModelProvider(lambda _request: next(replies))


def violation(error: GuardrailViolationError) -> str:
    # Each SDK words the wrapper differently; the Rust policy message is the shared part.
    return str(error).split("Content Policy Violation:", 1)[1].strip()


async def main() -> None:
    print("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
    metrics = MetricsInterceptor()
    events = []

    def observe(event: dict) -> None:
        events.append(event.get("event", "updated"))

    agent = Agent(request=AgentRequest(
        agent_name="secure_assistant",
        model_provider=scripted(
            ModelResponse(tool_calls=[ToolCall(name="search_knowledge", arguments={"topic": "quantum computing"})]),
            ModelResponse(content="Quantum computing uses qubits."),
        ),
        instructions="Answer briefly using the supplied knowledge tool.",
        tools=[search_knowledge],
        lifecycle=observe,
        lifecycle_observers=[metrics.observer()],
        guardrails={
            "tool_input": [{"blocked_keywords": ["secret_key", "social security"]}],
            "tool_output": [{"blocked_keywords": ["restricted"]}],
        },
    ))
    result = await agent.run_async("Explain quantum computing.")
    print("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
    print(f"   Assistant: {result.content}")
    print(f"   Lifecycle events: {', '.join(events)}")
    snapshot = metrics.metrics()
    print(f"   Rust metrics: {json.dumps({'calls': snapshot['calls'], 'errors': snapshot['errors']}, sort_keys=True, separators=(',', ':'))}")

    blocked_input = Agent(request=AgentRequest(
        agent_name="guardrail_input_check",
        model_provider=scripted(ModelResponse(tool_calls=[ToolCall(name="search_knowledge", arguments={"topic": "secret_key"})])),
        tools=[search_knowledge],
        guardrails={"tool_input": [{"blocked_keywords": ["secret_key"]}]},
    ))
    try:
        await blocked_input.run_async("Search for the supplied topic.")
        print("2. NOT BLOCKED")
    except GuardrailViolationError as error:
        print(f"2. Rust guardrail rejected the tool input: {violation(error)}")

    blocked_output = Agent(request=AgentRequest(
        agent_name="guardrail_output_check",
        model_provider=scripted(ModelResponse(tool_calls=[ToolCall(name="read_vault", arguments={"entry": "alpha"})])),
        tools=[read_vault],
        guardrails={"tool_output": [{"blocked_keywords": ["restricted"]}]},
    ))
    try:
        await blocked_output.run_async("Read the vault entry.")
        print("3. NOT BLOCKED")
    except GuardrailViolationError as error:
        print(f"3. Rust guardrail rejected the tool output: {violation(error)}")


if __name__ == "__main__":
    asyncio.run(main())
