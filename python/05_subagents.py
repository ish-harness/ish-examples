"""Example 05: Isolated Subagents.

Demonstrates:
- An AsyncSubagent: the lead Agent hands a task to a worker function that runs its own Agent
  (zero context pollution in the parent history)
- Scripted host models (the async_model_handler member) for both agents, so it runs offline
"""
import asyncio

from ish import Agent, AsyncSubagent, AsyncTool


def scripted(*responses):
    replies = iter(responses)

    async def reply(request, chunks):
        return next(replies)

    return reply


# 1. Specialized tools for subagents
async def search_market_data(arguments, cancellation):
    return f"Sector {arguments['sector']}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure."


SEARCH_MARKET_DATA = AsyncTool(
    "search_market_data", "Fetch recent trends for a market sector.", "sector: string", search_market_data)


async def demo_sync_isolated_delegation():
    print("=== Example 05: Isolated Subagents ===")

    # 2. Worker subagent: its function runs a separate agent with its own tools and model
    async def market_analyst(arguments, cancellation):
        worker = Agent(
            name="market_analyst",
            instructions="You analyze market trends concisely in 2 sentences.",
            tools=[SEARCH_MARKET_DATA],
            async_model_handler=scripted(
                {"tool_calls": [{"id": "call_1", "name": "search_market_data", "arguments": {"sector": "Semiconductor"}}]},
                {"content": "Semiconductors grew 14.2% YoY. Cloud AI infrastructure is the top driver."},
            ),
        )
        return (await worker.run_async(arguments["prompt"])).content

    # 3. Lead agent has market_analyst as an isolated subagent primitive
    lead = Agent(
        name="lead_strategist",
        instructions="You are a lead strategist. Delegate market research to your market_analyst subagent.",
        subagents=[AsyncSubagent("market_analyst", "Analyzes market trends for a sector.", market_analyst)],
        async_model_handler=scripted(
            {"tool_calls": [{"id": "call_2", "name": "task", "arguments": {"subagent_name": "market_analyst", "prompt": "Analyze the Semiconductor market."}}]},
            {"content": "Executive briefing: Semiconductors grew 14.2% YoY, led by Cloud AI infrastructure."},
        ),
    )

    prompt = "Give me an executive briefing on the Semiconductor market."
    print(f"User: {prompt}")
    res = await lead.run_async(prompt)
    print(f"Lead Strategist Response: {res.content}")
    print(f"Parent conversation history turns: {len(res.history or [])}")
    print("Notice: Subagent tool calls and internal deliberations were isolated to the child!")


async def main():
    await demo_sync_isolated_delegation()


if __name__ == "__main__":
    asyncio.run(main())
