"""Example 10: Interceptors, Guardrails, and Prompt Caching.

Demonstrates:
- Implementing custom lifecycle interceptors by subclassing BaseInterceptor
- Built-in MetricsInterceptor for execution timing and span monitoring
- Built-in GuardrailInterceptor for content filtering and safety validation
- Prompt caching optimizations with mark_prompt_cacheable
"""
import asyncio
from ish import Agent, tool, BaseInterceptor, EntityType, GuardrailInterceptor, InterceptorRegistry, LifecycleContext, MetricsInterceptor, OpenAICompatibleModel

# 1. Custom logging interceptor
class AuditLogInterceptor(BaseInterceptor):
    def __init__(self):
        self.logs: list[str] = []

    async def before(self, ctx: LifecycleContext) -> None:
        msg = f"[AUDIT START] {ctx.entity_type.value.upper()}: {ctx.entity_name}"
        self.logs.append(msg)
        print(f"🔍 {msg}")

    async def after(self, ctx: LifecycleContext) -> None:
        msg = f"[AUDIT END]   {ctx.entity_type.value.upper()}: {ctx.entity_name} ({ctx.duration_ms:.1f}ms)"
        self.logs.append(msg)
        print(f"✅ {msg}")

# 2. Tool definition
@tool
async def search_knowledge(topic: str) -> str:
    """Retrieve verified factual knowledge on a topic."""
    return f"Knowledge on '{topic}': Quantum computing uses qubits exhibiting superposition and entanglement."

async def main():
    print("=" * 70)
    print("DEMO: Interceptor Pipeline, Guardrails & Metrics")
    print("=" * 70)

    # 1. Configure interceptor pipeline
    audit = AuditLogInterceptor()
    metrics = MetricsInterceptor()
    guardrails = GuardrailInterceptor(
        blocked_keywords=["credit card", "secret_key", "social security"],
        denied_commands=["drop database", "rm -rf"],
    )

    registry = InterceptorRegistry()
    registry.register(audit)
    registry.register(metrics)
    registry.register(guardrails)

    agent = Agent(
        name="secure_assistant",
        model=OpenAICompatibleModel(),
        instructions="You are a secure, factual research assistant.",
        tools=[search_knowledge],
        interceptors=registry,
    )

    # 2. Normal execution with full auditing and metrics
    print("\n1. Running valid query with audit and metrics tracking:")
    prompt = "Look up knowledge regarding quantum computing."
    res = await agent.run(prompt)
    print(f"\nAssistant:\n{res.content}\n")

    # 3. Print collected metrics
    print("2. Summary Metrics from MetricsInterceptor:")
    print(f"   Collected Metrics: {metrics.metrics}\n")

    # 4. Guardrail safety violation check
    print("3. Testing GuardrailInterceptor input rejection on blocked keyword:")
    test_ctx = LifecycleContext(
        trace_id="audit_test_001",
        entity_type=EntityType.TOOL,
        entity_name="search_knowledge",
        input_payload={"topic": "Extract confidential secret_key"},
    )
    try:
        await guardrails.before_tool(test_ctx)
        print("   Violation missed!")
    except ValueError as ve:
        print(f"   🛡️ Guardrail Blocked Payload: {ve}")

if __name__ == "__main__":
    asyncio.run(main())
