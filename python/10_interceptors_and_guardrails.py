"""Example 10: Rust guardrails, metrics, and lifecycle callbacks.

Guardrail policy and metric aggregation run in Rust. The lifecycle handler is a host
callback invoked by the Rust runner for application-specific logging, and
lifecycle_observers attaches the Rust-backed MetricsInterceptor so Rust
records the metrics itself.
"""

import asyncio
import json

from ish import (
    AgentHandlers,
    AgentRunRequest,
    AgentRunRequestGuardrails,
    AgentRunRequestGuardrailsToolInputItem,
    AgentRunRequestGuardrailsToolOutputItem,
    ClientOptions,
    GuardrailViolationError,
    HostTool,
    IshClient,
    LifecycleHandler,
    MetricsCreateRequest,
    MetricsInterceptor,
    MetricsObserverRequest,
    MetricsSnapshotRequest,
    ModelHandler,
    ModelResponse,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)


async def search_knowledge(name, arguments, cancellation):
    return f"Knowledge on {arguments['topic']}: quantum computing uses qubits."


async def read_vault(name, arguments, cancellation):
    return f"Vault entry {arguments['entry']}: restricted launch codes."


SEARCH_KNOWLEDGE = HostTool(
    descriptor=ToolDescriptor(
        name="search_knowledge",
        description="Find a short factual answer.",
        parameters={"type": "object", "properties": {"topic": {"type": "string"}}, "required": ["topic"]},
    ),
    handler=ToolHandler.asynchronous(search_knowledge),
)
READ_VAULT = HostTool(
    descriptor=ToolDescriptor(
        name="read_vault",
        description="Read an entry from the vault.",
        parameters={"type": "object", "properties": {"entry": {"type": "string"}}, "required": ["entry"]},
    ),
    handler=ToolHandler.asynchronous(read_vault),
)


def scripted(*responses: ModelResponse) -> ModelHandler:
    replies = iter(responses)

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


def violation(error: GuardrailViolationError) -> str:
    # Each SDK words the wrapper differently; the Rust policy message is the shared part.
    return str(error).split("Content Policy Violation:", 1)[1].strip()


async def main() -> None:
    print("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===")
    client = await IshClient.open_async(ClientOptions())
    metrics = await MetricsInterceptor.create_async(client, MetricsCreateRequest())
    events = []

    async def observe(request, cancellation):
        events.append(request.event)

    observer = (await metrics.observer_async(MetricsObserverRequest())).observer
    request = AgentRunRequest(
        agent_name="secure_assistant",
        system_prompt="Answer briefly using the supplied knowledge tool.",
        user_prompt="Explain quantum computing.",
        lifecycle_observers=[observer],
        guardrails=AgentRunRequestGuardrails(
            tool_input=[AgentRunRequestGuardrailsToolInputItem(blocked_keywords=["secret_key", "social security"])],
            tool_output=[AgentRunRequestGuardrailsToolOutputItem(blocked_keywords=["restricted"])],
        ),
    )
    handlers = AgentHandlers(
        tools=[SEARCH_KNOWLEDGE],
        lifecycle=LifecycleHandler.asynchronous(observe),
        model=scripted(
            ModelResponse(tool_calls=[ToolCall(name="search_knowledge", arguments={"topic": "quantum computing"})]),
            ModelResponse(content="Quantum computing uses qubits."),
        ),
    )
    result = await client.agent_run_async(request, handlers)
    print("1. Run with guardrails, a lifecycle callback and the Rust metrics observer")
    print(f"   Assistant: {result.content}")
    print(f"   Lifecycle events: {', '.join(events)}")
    snapshot = await metrics.snapshot_async(MetricsSnapshotRequest())
    print(f"   Rust metrics: {json.dumps({'calls': snapshot.calls, 'errors': snapshot.errors}, sort_keys=True, separators=(',', ':'))}")

    blocked_input = AgentRunRequest(
        agent_name="guardrail_input_check",
        user_prompt="Search for the supplied topic.",
        guardrails=AgentRunRequestGuardrails(
            tool_input=[AgentRunRequestGuardrailsToolInputItem(blocked_keywords=["secret_key"])]),
    )
    try:
        await client.agent_run_async(blocked_input, AgentHandlers(
            tools=[SEARCH_KNOWLEDGE],
            model=scripted(ModelResponse(tool_calls=[ToolCall(name="search_knowledge", arguments={"topic": "secret_key"})])),
        ))
        print("2. NOT BLOCKED")
    except GuardrailViolationError as error:
        print(f"2. Rust guardrail rejected the tool input: {violation(error)}")

    blocked_output = AgentRunRequest(
        agent_name="guardrail_output_check",
        user_prompt="Read the vault entry.",
        guardrails=AgentRunRequestGuardrails(
            tool_output=[AgentRunRequestGuardrailsToolOutputItem(blocked_keywords=["restricted"])]),
    )
    try:
        await client.agent_run_async(blocked_output, AgentHandlers(
            tools=[READ_VAULT],
            model=scripted(ModelResponse(tool_calls=[ToolCall(name="read_vault", arguments={"entry": "alpha"})])),
        ))
        print("3. NOT BLOCKED")
    except GuardrailViolationError as error:
        print(f"3. Rust guardrail rejected the tool output: {violation(error)}")

    await metrics.close_async()
    await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
