"""Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.

Demonstrates:
- In-process real-time token and tool event streaming via async generator
- Native HTTP & SSE API server (AgentHttpServer over the Rust HTTP server)
- Making client requests to GET /health, POST /run, and GET /stream (SSE)
- A scripted host model, so it runs offline
"""
import asyncio
import json
import httpx
from ish import Agent, AgentHttpServer, AgentRequest, HostModelProvider, HttpAgentAdapter, IshClient, ModelResponse, ToolCall, tool

# 1. Custom tool
@tool
async def get_system_load() -> str:
    """Check current system CPU and memory load."""
    return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42"

def scripted_model() -> HostModelProvider:
    replies = iter([
        ModelResponse(tool_calls=[ToolCall(name="get_system_load", arguments={})]),
        ModelResponse(content="CPU load is 18.4% and memory use is 6.2GB of 32GB."),
        ModelResponse(content="15 * 8 is 120."),
        ModelResponse(content="Bonjour !"),
    ])
    return HostModelProvider(lambda _request: next(replies))

agent = Agent(request=AgentRequest(
    agent_name="stream_demo_agent",
    model_provider=scripted_model(),
    instructions="You are a real-time system monitoring assistant.",
    tools=[get_system_load],
))

async def demo_in_process_streaming():
    print("PART 1: In-Process Real-Time Event Streaming")

    prompt = "Check current system load and summarize in 2 sentences."
    print(f"User: {prompt}")

    token_count = 0
    async for event in agent.stream_async(prompt):
        if event.event_type == "token":
            print(f"   Event: token {event.data}")
            token_count += 1
        elif event.event_type in ("tool_start", "tool_end"):
            print(f"   Event: {event.event_type} {event.data.get('name')}")
        elif event.event_type == "done":
            print("   Event: done")
    print(f"   Streamed {token_count} token chunks.")

async def demo_native_http_server():
    print("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)")

    server = AgentHttpServer(
        IshClient(),
        HttpAgentAdapter(run=agent.run_async, stream=agent.stream_async),
        {"host": "127.0.0.1", "port": 0},
    )
    port = server.start()["port"]

    try:
        async with httpx.AsyncClient(base_url=f"http://127.0.0.1:{port}", timeout=15.0) as client:
            # 1. Health check
            health_resp = await client.get("/health")
            health_resp.raise_for_status()
            health = json.dumps(health_resp.json(), sort_keys=True, separators=(",", ":"))
            print(f"1. GET /health -> Status {health_resp.status_code}: {health}")

            # 2. Synchronous run endpoint
            run_resp = await client.post("/run", json={"prompt": "What is 15 * 8?"})
            run_resp.raise_for_status()
            run_data = run_resp.json()
            print(f"2. POST /run -> Status {run_resp.status_code}")
            print(f"   Output: {run_data.get('content')}")
            print(f"   Trace recorded: {str(bool(run_data.get('trace_id'))).lower()}")

            # 3. Server-Sent Events (SSE) streaming endpoint
            async with client.stream("GET", "/stream?prompt=Say+hello+in+French") as sse_resp:
                sse_resp.raise_for_status()
                content_type = sse_resp.headers.get("content-type", "").split(";")[0]
                print(f"3. GET /stream (Server-Sent Events) -> Status {sse_resp.status_code} ({content_type})")
                events, token_text = [], ""
                async for line in sse_resp.aiter_lines():
                    if line.startswith("event:"):
                        events.append(line[len("event:"):].strip())
                    elif line.startswith("data:") and events and events[-1] == "token":
                        token_text = json.loads(line[len("data:"):])["data"]
                print(f"   SSE events: {', '.join(events)}")
                print(f"   SSE token data: {token_text}")

    finally:
        await server.stop_async()

async def main():
    print("=== Example 09: Streaming & HTTP/SSE Server ===")
    await demo_in_process_streaming()
    await demo_native_http_server()

if __name__ == "__main__":
    asyncio.run(main())
