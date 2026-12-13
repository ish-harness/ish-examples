import asyncio
import os
from ish import Agent, AgentRequest, HostModelProvider, ModelResponse, ToolCall, tool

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

# 2. Pick the model: a live one by name when OPENAI_API_KEY is set, otherwise a scripted host model
def scripted_model() -> HostModelProvider:
    replies = iter([
        ModelResponse(tool_calls=[
            ToolCall(name="get_weather", arguments={"city": "Tokyo"}),
            ToolCall(name="calculate_trip_cost", arguments={"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
        ]),
        ModelResponse(content="Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
    ])
    return HostModelProvider(lambda _request: next(replies))

live = bool(os.environ.get("OPENAI_API_KEY"))

# 3. Create the Agent
agent = Agent(request=AgentRequest(
    agent_name="travel_concierge",
    model=os.environ.get("OPENAI_MODEL", "gpt-4o-mini") if live else None,
    model_provider=None if live else scripted_model(),
    instructions="You are a helpful travel planning assistant.",
    tools=[get_weather, calculate_trip_cost],
))

async def main():
    prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
    print(f"\nUser: {prompt}\n")
    result = await agent.run_async(prompt)
    print(f"\nAssistant:\n{result.content}")
    print(f"\nCompleted in {result.duration_ms:.1f}ms with {result.tool_calls_count} tool calls.")

if __name__ == "__main__":
    asyncio.run(main())
