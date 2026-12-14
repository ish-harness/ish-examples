"""Example 05: Isolated Subagents.

Demonstrates:
- Synchronous isolated subagent handoff (zero context pollution in parent history)
- Scripted host models for both agents, so it runs offline
"""
import asyncio
from ish import Agent, AgentRequest, HostModelProvider, ModelResponse, Subagent, ToolCall, tool

def scripted(*responses: ModelResponse) -> HostModelProvider:
    replies = iter(responses)
    return HostModelProvider(lambda _request: next(replies))

# 1. Specialized tools for subagents
@tool
async def search_market_data(sector: str) -> str:
    """Fetch recent trends for a market sector."""
    return f"Sector {sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure."

# 2. Worker Subagents
market_analyst = Agent(request=AgentRequest(
    agent_name="market_analyst",
    model_provider=scripted(
        ModelResponse(tool_calls=[ToolCall(name="search_market_data", arguments={"sector": "Semiconductor"})]),
        ModelResponse(content="Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
    ),
    instructions="You analyze market trends concisely in 2 sentences.",
    tools=[search_market_data],
))

async def demo_sync_isolated_delegation():
    print("=== Example 05: Isolated Subagents ===")

    # Lead agent has market_analyst as an isolated subagent primitive
    lead = Agent(request=AgentRequest(
        agent_name="lead_strategist",
        model_provider=scripted(
            ModelResponse(tool_calls=[ToolCall(name="task", arguments={"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})]),
            ModelResponse(content="Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
        ),
        instructions="You are a lead strategist. Delegate market research to your market_analyst subagent.",
        subagents=[Subagent(agent_instance=market_analyst, name="market_analyst", description="Analyzes market trends for a sector.")],
    ))

    prompt = "Give me an executive briefing on the Semiconductor market."
    print(f"User: {prompt}")
    res = await lead.run_async(prompt)
    print(f"Lead Strategist Response: {res.content}")
    print(f"Parent conversation history turns: {len(res.history)}")
    print("Notice: Subagent tool calls and internal deliberations were isolated to the child!")

async def main():
    await demo_sync_isolated_delegation()

if __name__ == "__main__":
    asyncio.run(main())
