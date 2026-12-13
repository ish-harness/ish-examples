"""Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.

Demonstrates:
- In-process real-time token and tool event streaming via async generator
- Native HTTP & SSE API server (AgentHttpServer over the Rust HTTP server)
- Making client requests to GET /health, POST /run, and GET /stream (SSE)
- A live model by name when OPENAI_API_KEY is set, otherwise a scripted host model, so it runs offline
"""
import asyncio
import os
import httpx
from ish import Agent, AgentHttpServer, AgentRequest, HostModelProvider, HttpAgentAdapter, IshClient, ModelResponse, ToolCall, tool

# 1. Custom tool
@tool
async def get_system_load() -> str:
    """Check current system CPU and memory load."""
    return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42"

LIVE = bool(os.environ.get("OPENAI_API_KEY"))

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
    model="gpt-4o-mini" if LIVE else None,
    model_provider=None if LIVE else scripted_model(),
    instructions="You are a real-time system monitoring assistant.",
    tools=[get_system_load],
))

async def demo_in_process_streaming():
    print("=" * 70)
    print("PART 1: In-Process Real-Time Event Streaming (agent.stream_async)")
    print("=" * 70)

    prompt = "Check current system load and summarize in 2 sentences."
    print(f"\nUser: {prompt}\nStreaming response: ", end="", flush=True)

    token_count = 0
    final_text = ""
    async for event in agent.stream_async(prompt):
        if event.event_type == "token":
            print(event.data, end="", flush=True)
            final_text += str(event.data)
            token_count += 1
        elif event.event_type == "tool_start":
            tool_name = event.data.get("tool") or event.data.get("name")
            print(f"\n[Tool Started: {tool_name}]", flush=True)
        elif event.event_type == "tool_end":
            tool_name = event.data.get("tool") or event.data.get("name")
            print(f"[Tool Finished: {tool_name}]\n", flush=True)
        elif event.event_type == "done":
            if not final_text and event.data.get("content"):
                print(event.data["content"], flush=True)

    print(f"\nStream complete ({token_count} token chunks streamed).\n")

async def demo_native_http_server():
    print("=" * 70)
    print("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)")
    print("=" * 70)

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
            print(f"1. GET /health -> Status {health_resp.status_code}: {health_resp.json()}")

            # 2. Synchronous run endpoint
            print("\n2. POST /run:")
            run_resp = await client.post("/run", json={"prompt": "What is 15 * 8?"})
            run_resp.raise_for_status()
            print(f"   Status {run_resp.status_code}")
            run_data = run_resp.json()
            print(f"   Output: {run_data.get('content')}")
            print(f"   Trace ID: {run_data.get('trace_id')} ({run_data.get('duration_ms', 0):.1f}ms)")

            # 3. Server-Sent Events (SSE) streaming endpoint
            print("\n3. GET /stream (Server-Sent Events):")
            async with client.stream("GET", "/stream?prompt=Say+hello+in+French") as sse_resp:
                sse_resp.raise_for_status()
                print(f"   Status {sse_resp.status_code} ({sse_resp.headers.get('content-type')})")
                print("   SSE chunks received:")
                async for line in sse_resp.aiter_lines():
                    if line.startswith("data:"):
                        print(f"   {line[:80]}...")

    finally:
        await server.stop_async()

async def main():
    await demo_in_process_streaming()
    await demo_native_http_server()

if __name__ == "__main__":
    asyncio.run(main())
