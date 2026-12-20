"""Example 01: Quickstart.

Demonstrates:
- No setup: an Agent is a value, built from its members
- Two tools, each an AsyncTool over a plain function with a short-form parameter string
- One run, agent.run_async(prompt), answered by one AgentRunResponse
- A scripted host model (the async_model_handler member) that answers offline: first it calls both tools, then it answers
"""
import asyncio

from ish import Agent, AsyncTool, Tool


# 1. Tools: a name, a description, the parameters and the function that runs the tool
async def get_weather(arguments, cancellation):
    return f"Weather in {arguments['city']}: 72°F, Clear skies"


async def calculate_trip_cost(arguments, cancellation):
    total = arguments["days"] * arguments["hotel_rate"] + arguments["flight_cost"]
    return f"Estimated trip cost for {arguments['days']} days: ${total:.2f}"


TOOLS: list[Tool] = [
    AsyncTool("get_weather", "Get current weather conditions for a city.", "city: string", get_weather),
    AsyncTool(
        "calculate_trip_cost",
        "Calculate total estimated trip cost.",
        "days: integer, hotel_rate: number, flight_cost: number",
        calculate_trip_cost,
    ),
]


# 2. A scripted host model: each call to the model returns the next reply
def scripted_model():
    replies = iter([
        {"tool_calls": [
            {"id": "call_1", "name": "get_weather", "arguments": {"city": "Tokyo"}},
            {"id": "call_2", "name": "calculate_trip_cost", "arguments": {"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}},
        ]},
        {"content": "Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."},
    ])

    async def reply(request, chunks):
        return next(replies)

    return reply


async def main():
    prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
    print("=== Example 01: Quickstart ===")
    print("Tools: get_weather, calculate_trip_cost")
    print(f"User: {prompt}")

    # 3. Build the agent and run it: there is no client to open or close
    agent = Agent(
        name="travel_concierge",
        instructions="You are a helpful travel planning assistant.",
        tools=TOOLS,
        async_model_handler=scripted_model(),
    )
    result = await agent.run_async(prompt)
    print(f"Assistant: {result.content}")
    print(f"Tool calls: {result.tool_calls_count}")


if __name__ == "__main__":
    asyncio.run(main())
