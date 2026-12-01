import asyncio
import os
from ish import Agent, tool, InterceptorRegistry, LifecycleContext, OpenAICompatibleModel

# 1. Define tools with standard async Python
@tool
async def get_weather(city: str) -> str:
    """Get current weather conditions for a city."""
    return f"Weather in {city}: 72°F, Clear skies"

@tool
async def calculate_trip_cost(days: int, hotel_rate: float, flight_cost: float) -> str:
    """Calculate total estimated trip cost."""
    total = (days * hotel_rate) + flight_cost
    return f"Estimated trip cost for {days} days: ${total:.2f}"

# 2. Attach lifecycle hooks via interceptors
interceptors = InterceptorRegistry()

@interceptors.before()
def on_before(ctx: LifecycleContext):
    print(f"👉 [START] {ctx.entity_type.value.upper()}: {ctx.entity_name}")

@interceptors.after()
def on_after(ctx: LifecycleContext):
    print(f"✅ [DONE]  {ctx.entity_type.value.upper()}: {ctx.entity_name} ({ctx.duration_ms:.1f}ms)")

# 3. Create the Agent
agent = Agent(
    name="travel_concierge",
    model=OpenAICompatibleModel(
        model=os.environ.get("OPENAI_MODEL", "gpt-4o-mini"),
    ),
    instructions="You are a helpful travel planning assistant.",
    tools=[get_weather, calculate_trip_cost],
    interceptors=interceptors,
)

async def main():
    prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
    print(f"\nUser: {prompt}\n")
    result = await agent.run(prompt)
    print(f"\nAssistant:\n{result.content}")
    print(f"\nCompleted in {result.duration_ms:.1f}ms with {result.tool_calls_count} tool calls.")

if __name__ == "__main__":
    asyncio.run(main())
