"""Example 05: Isolated Subagents.

Demonstrates:
- Synchronous isolated subagent handoff (zero context pollution in parent history)
"""
import asyncio
from ish import Agent, tool, OpenAICompatibleModel

# 1. Specialized tools for subagents
@tool
async def search_market_data(sector: str) -> str:
    """Fetch recent trends for a market sector."""
    return f"Sector {sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure."

# 2. Worker Subagents
market_analyst = Agent(
    name="market_analyst",
    model=OpenAICompatibleModel(),
    instructions="You analyze market trends concisely in 2 sentences.",
    tools=[search_market_data],
)

async def demo_sync_isolated_delegation():
    print("=" * 70)
    print("PART 1: Synchronous Isolated Delegation (Single Handoff)")
    print("=" * 70)

    # Lead agent has market_analyst as an isolated subagent primitive
    lead = Agent(
        name="lead_strategist",
        model=OpenAICompatibleModel(),
        instructions="You are a lead strategist. Delegate market research to your market_analyst subagent.",
        subagents=[market_analyst],
    )

    prompt = "Give me an executive briefing on the Semiconductor market."
    print(f"\nUser: {prompt}\n")
    res = await lead.run(prompt)
    print(f"Lead Strategist Response:\n{res.content}")
    print(f"Parent conversation history turns: {len(res.history)}")
    print("Notice: Subagent tool calls and internal deliberations were isolated to the child!")

async def main():
    await demo_sync_isolated_delegation()

if __name__ == "__main__":
    asyncio.run(main())
