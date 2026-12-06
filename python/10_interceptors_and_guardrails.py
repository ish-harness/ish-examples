"""Example 10: Rust guardrails, metrics, and lifecycle callbacks.

Guardrail policy and metric aggregation run in Rust. ``native_lifecycle`` is a
host callback invoked by the Rust runner; it can forward events to the
Rust-backed MetricsInterceptor or perform application-specific logging.
"""

import asyncio

from ish import (
    Agent,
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


async def main() -> None:
    metrics = MetricsInterceptor()

    def observe(event: dict) -> None:
        metrics.on_lifecycle(event)
        print(f"Lifecycle event: {event.get('event', 'updated')}")

    model_responses = iter(
        [
            ModelResponse(
                tool_calls=[
                    ToolCall(
                        name="search_knowledge",
                        arguments={"topic": "quantum computing"},
                    )
                ]
            ),
            ModelResponse(content="Quantum computing uses qubits."),
        ]
    )
    agent = Agent(
        name="secure_assistant",
        model=HostModelProvider(lambda _request: next(model_responses)),
        instructions="Answer briefly using the supplied knowledge tool.",
        tools=[search_knowledge],
        native_lifecycle=observe,
        guardrails={
            "tool_input": [{"blocked_keywords": ["secret_key", "social security"]}],
            "tool_output": [{"blocked_keywords": ["restricted"]}],
        },
    )
    try:
        result = await agent.run("Explain quantum computing.")
        print(f"Assistant: {result.content}")
        print(f"Rust metrics snapshot: {metrics.metrics}")
    finally:
        agent.close()

    blocked_model = HostModelProvider(
        lambda _request: ModelResponse(
            tool_calls=[
                ToolCall(
                    name="search_knowledge",
                    arguments={"topic": "secret_key"},
                )
            ]
        )
    )
    blocked = Agent(
        name="guardrail_check",
        model=blocked_model,
        tools=[search_knowledge],
        guardrails={"tool_input": [{"blocked_keywords": ["secret_key"]}]},
    )
    try:
        try:
            await blocked.run("Search for the supplied topic.")
        except GuardrailViolationError as error:
            print(f"Rust guardrail rejected the tool call: {error}")
    finally:
        blocked.close()


if __name__ == "__main__":
    asyncio.run(main())
