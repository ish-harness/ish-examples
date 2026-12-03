"""Example 05: Isolated Subagents & Parallel Async Delegation Fleet.

Demonstrates:
- Synchronous isolated subagent handoff (zero context pollution in parent history)
- Asynchronous delegation fleet (non-blocking background workers)
- Recording guidance on a durable job via update_subagent
- Polling, listing, and collecting subagent results
"""
import asyncio
from ish import Agent, tool, AsyncDelegationFleet, OpenAICompatibleModel

# 1. Specialized tools for subagents
@tool
async def search_market_data(sector: str) -> str:
    """Fetch recent trends for a market sector."""
    return f"Sector {sector}: Growth 14.2% YoY, Top driver: Cloud AI infrastructure."

@tool
async def analyze_risks(sector: str) -> str:
    """Analyze regulatory and competitive risks."""
    return f"Sector {sector} Risks: Supply chain constraints, High compute energy requirements."

# 2. Worker Subagents
market_analyst = Agent(
    name="market_analyst",
    model=OpenAICompatibleModel(),
    instructions="You analyze market trends concisely in 2 sentences.",
    tools=[search_market_data],
)

risk_analyst = Agent(
    name="risk_analyst",
    model=OpenAICompatibleModel(),
    instructions="You evaluate risks concisely in 2 sentences.",
    tools=[analyze_risks],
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

async def demo_async_delegation_fleet():
    print("\n" + "=" * 70)
    print("PART 2: Asynchronous Background Fleet with Durable Job Guidance")
    print("=" * 70)

    # Create fleet containing both analysts
    fleet = AsyncDelegationFleet(subagents=[market_analyst, risk_analyst])
    tools = fleet.get_tools()

    print(f"Fleet injected {len(tools)} management tools:")
    for t in tools:
        print(f"   - {t.name}: {t.description}")

    # Launch two background analysis jobs simultaneously
    launch_tool = next(t for t in tools if t.name == "launch_subagent")
    check_tool = next(t for t in tools if t.name == "check_subagent")
    update_tool = next(t for t in tools if t.name == "update_subagent")
    list_tool = next(t for t in tools if t.name == "list_subagents")

    print("\n1. Launching background subagent jobs...")
    job1_msg = await launch_tool(
        subagent_name="market_analyst",
        prompt="Investigate the Renewable Energy market.",
    )
    job2_msg = await launch_tool(
        subagent_name="risk_analyst",
        prompt="Evaluate risks for Autonomous Vehicles.",
    )
    print(f"   {job1_msg}")
    print(f"   {job2_msg}")

    # Extract Job IDs (index 3 in single-quoted tokens)
    job1_id = job1_msg.split("'")[3]
    job2_id = job2_msg.split("'")[3]

    # Store guidance on the job record for work that reads it.
    print("\n2. Recording guidance on Job 1...")
    update_res = await update_tool(
        job_id=job1_id,
        message="Important: Focus specifically on Solar Photovoltaics efficiency.",
    )
    print(f"   {update_res}")

    # List active jobs
    print("\n3. Current fleet status:")
    print(await list_tool())

    # Wait for completion
    print("\n4. Waiting for background jobs to finish...")
    for jid in [job1_id, job2_id]:
        for _ in range(10):
            status = await check_tool(job_id=jid)
            if "completed" in status.lower() or "result" in status.lower():
                print(f"\n[JOB RESULT for {jid}]:\n{status}")
                break
            await asyncio.sleep(0.5)

async def main():
    await demo_sync_isolated_delegation()
    await demo_async_delegation_fleet()

if __name__ == "__main__":
    asyncio.run(main())
