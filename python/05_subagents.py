"""Example 05: Isolated Subagents.

Demonstrates:
- A host subagent: the lead agent hands a task to a worker that runs its own agent
  (zero context pollution in the parent history)
- Scripted host models for both agents, so it runs offline
"""
import asyncio

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    HostSubagent,
    HostSubagentDescriptor,
    HostTool,
    IshClient,
    ModelHandler,
    ModelResponse,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)


def scripted(*responses: ModelResponse) -> ModelHandler:
    replies = iter(responses)

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


# 1. Specialized tools for subagents
async def search_market_data(name, arguments, cancellation):
    return f"Sector {arguments['sector']}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure."


SEARCH_MARKET_DATA = HostTool(
    descriptor=ToolDescriptor(
        name="search_market_data",
        description="Fetch recent trends for a market sector.",
        parameters={"type": "object", "properties": {"sector": {"type": "string"}}, "required": ["sector"]},
    ),
    handler=ToolHandler.asynchronous(search_market_data),
)


async def demo_sync_isolated_delegation():
    print("=== Example 05: Isolated Subagents ===")
    client = await IshClient.open_async(ClientOptions())

    # 2. Worker subagent: its handler runs a separate agent with its own tools and model
    async def market_analyst(name, arguments, cancellation):
        worker = AgentRunRequest(
            agent_name="market_analyst",
            system_prompt="You analyze market trends concisely in 2 sentences.",
            user_prompt=arguments["prompt"],
        )
        worker_handlers = AgentHandlers(
            tools=[SEARCH_MARKET_DATA],
            model=scripted(
                ModelResponse(tool_calls=[ToolCall(id="call_1", name="search_market_data", arguments={"sector": "Semiconductor"})]),
                ModelResponse(content="Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
            ),
        )
        return (await client.agent_run_async(worker, worker_handlers)).content

    # 3. Lead agent has market_analyst as an isolated subagent primitive
    lead = AgentRunRequest(
        agent_name="lead_strategist",
        system_prompt="You are a lead strategist. Delegate market research to your market_analyst subagent.",
        user_prompt="Give me an executive briefing on the Semiconductor market.",
    )
    lead_handlers = AgentHandlers(
        host_subagents=[HostSubagent(
            descriptor=HostSubagentDescriptor(
                name="market_analyst", description="Analyzes market trends for a sector."),
            handler=ToolHandler.asynchronous(market_analyst),
        )],
        model=scripted(
            ModelResponse(tool_calls=[ToolCall(id="call_2", name="task", arguments={"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})]),
            ModelResponse(content="Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
        ),
    )

    print(f"User: {lead.user_prompt}")
    res = await client.agent_run_async(lead, lead_handlers)
    print(f"Lead Strategist Response: {res.content}")
    print(f"Parent conversation history turns: {len(res.history or [])}")
    print("Notice: Subagent tool calls and internal deliberations were isolated to the child!")
    await client.close_async()


async def main():
    await demo_sync_isolated_delegation()


if __name__ == "__main__":
    asyncio.run(main())
