"""Example 05: Isolated Subagents.

Demonstrates:
- Synchronous isolated subagent handoff (zero context pollution in parent history)
- A live model by name when OPENAI_API_KEY is set, otherwise scripted host models, so it runs offline
"""
import asyncio
import os
from ish import Agent, AgentRequest, HostModelProvider, ModelResponse, ToolCall, tool

LIVE = bool(os.environ.get("OPENAI_API_KEY"))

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
    model="gpt-4o-mini" if LIVE else None,
    model_provider=None if LIVE else scripted(
        ModelResponse(tool_calls=[ToolCall(name="search_market_data", arguments={"sector": "Semiconductor"})]),
        ModelResponse(content="Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."),
    ),
    instructions="You analyze market trends concisely in 2 sentences.",
    tools=[search_market_data],
))

async def demo_sync_isolated_delegation():
    print("=" * 70)
    print("PART 1: Synchronous Isolated Delegation (Single Handoff)")
    print("=" * 70)

    # Lead agent has market_analyst as an isolated subagent primitive
    lead = Agent(request=AgentRequest(
        agent_name="lead_strategist",
        model="gpt-4o-mini" if LIVE else None,
        model_provider=None if LIVE else scripted(
            ModelResponse(tool_calls=[ToolCall(name="task", arguments={"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."})]),
            ModelResponse(content="Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."),
        ),
        instructions="You are a lead strategist. Delegate market research to your market_analyst subagent.",
        subagents=[market_analyst],
    ))

    prompt = "Give me an executive briefing on the Semiconductor market."
    print(f"\nUser: {prompt}\n")
    res = await lead.run_async(prompt)
    print(f"Lead Strategist Response:\n{res.content}")
    print(f"Parent conversation history turns: {len(res.history)}")
    print("Notice: Subagent tool calls and internal deliberations were isolated to the child!")

async def main():
    await demo_sync_isolated_delegation()

if __name__ == "__main__":
    asyncio.run(main())
