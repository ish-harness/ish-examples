"""Example 01: Quickstart.

Demonstrates:
- Opening the explicit IshClient
- Two host tools, each a ToolDescriptor plus a ToolHandler
- One typed AgentRunRequest answered by one typed AgentRunResponse
- A scripted host model that answers offline: first it calls both tools, then it answers
"""
import asyncio

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    HostTool,
    IshClient,
    ModelHandler,
    ModelResponse,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)


# 1. Host tools: the descriptor tells the model what the tool is, the handler runs it
async def get_weather(name, arguments, cancellation):
    return f"Weather in {arguments['city']}: 72°F, Clear skies"


async def calculate_trip_cost(name, arguments, cancellation):
    total = arguments["days"] * arguments["hotel_rate"] + arguments["flight_cost"]
    return f"Estimated trip cost for {arguments['days']} days: ${total:.2f}"


TOOLS = [
    HostTool(
        descriptor=ToolDescriptor(
            name="get_weather",
            description="Get current weather conditions for a city.",
            parameters={
                "type": "object",
                "properties": {"city": {"type": "string"}},
                "required": ["city"],
            },
        ),
        handler=ToolHandler.asynchronous(get_weather),
    ),
    HostTool(
        descriptor=ToolDescriptor(
            name="calculate_trip_cost",
            description="Calculate total estimated trip cost.",
            parameters={
                "type": "object",
                "properties": {
                    "days": {"type": "integer"},
                    "hotel_rate": {"type": "number"},
                    "flight_cost": {"type": "number"},
                },
                "required": ["days", "hotel_rate", "flight_cost"],
            },
        ),
        handler=ToolHandler.asynchronous(calculate_trip_cost),
    ),
]


# 2. A scripted host model: each call to the model returns the next reply
def scripted_model() -> ModelHandler:
    replies = iter([
        ModelResponse(tool_calls=[
            ToolCall(id="call_1", name="get_weather", arguments={"city": "Tokyo"}),
            ToolCall(id="call_2", name="calculate_trip_cost", arguments={"days": 5, "hotel_rate": 150.0, "flight_cost": 900.0}),
        ]),
        ModelResponse(content="Tokyo is 72°F with clear skies. The 5-day trip is about $1650.00."),
    ])

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


async def main():
    prompt = "I want to visit Tokyo for 5 days. Check the weather and calculate cost if hotel is $150/night and flight is $900."
    print("=== Example 01: Quickstart ===")
    print("Tools: get_weather, calculate_trip_cost")
    print(f"User: {prompt}")

    # 3. Open the client, run the agent, close the client
    client = await IshClient.open_async(ClientOptions())
    try:
        request = AgentRunRequest(
            agent_name="travel_concierge",
            system_prompt="You are a helpful travel planning assistant.",
            user_prompt=prompt,
        )
        handlers = AgentHandlers(tools=TOOLS, model=scripted_model())
        result = await client.agent_run_async(request, handlers)
        print(f"Assistant: {result.content}")
        print(f"Tool calls: {result.tool_calls_count}")
    finally:
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
