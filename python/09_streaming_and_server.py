"""Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.

Demonstrates:
- In-process real-time token and tool event streaming through an AgentStream (agent.stream)
- Native HTTP & SSE API server (HttpServer over the Rust HTTP server, its handlers given as Tool values)
- Making client requests to GET /health, POST /run, and GET /stream (SSE)
- A scripted host model (the model_handler member), so it runs offline
"""
import asyncio
import json

import httpx

from ish import Agent, HttpServer, Tool


# 1. Custom tool (a stream and the HTTP server call blocking functions)
def get_system_load(arguments, cancellation):
    return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42"


SYSTEM_LOAD_TOOL = Tool("get_system_load", "Check current system CPU and memory load.", "", get_system_load)


def scripted_model():
    replies = iter([
        {"tool_calls": [{"id": "call_1", "name": "get_system_load", "arguments": {}}]},
        {"content": "CPU load is 18.4% and memory use is 6.2GB of 32GB."},
        {"content": "15 * 8 is 120."},
        {"content": "Bonjour !"},
    ])

    def reply(request, chunks):
        return next(replies)

    return reply


AGENT = Agent(
    name="stream_demo_agent",
    instructions="You are a real-time system monitoring assistant.",
    tools=[SYSTEM_LOAD_TOOL],
    model_handler=scripted_model(),
)


async def demo_in_process_streaming():
    print("PART 1: In-Process Real-Time Event Streaming")

    prompt = "Check current system load and summarize in 2 sentences."
    print(f"User: {prompt}")

    token_count = 0
    async with AGENT.stream(prompt) as stream:
        async for event in stream:
            if event.event_type == "token":
                print(f"   Event: token {event.data}")
                token_count += 1
            elif event.event_type in ("tool_start", "tool_end"):
                print(f"   Event: {event.event_type} {(event.data or {}).get('name')}")
            elif event.event_type == "done":
                print("   Event: done")
    print(f"   Streamed {token_count} token chunks.")


async def demo_native_http_server():
    print("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)")

    streams = {}

    # The server calls these functions: run answers POST /run, stream/stream_next/stream_close
    # feed GET /stream one event at a time.
    def run(arguments, cancellation):
        result = AGENT.run(arguments["prompt"])
        return {"content": result.content, "trace_id": result.trace_id}

    def stream_open(arguments, cancellation):
        streams[arguments["request_id"]] = AGENT.stream(arguments["prompt"])

    def stream_next(arguments, cancellation):
        event = next(streams[arguments["request_id"]], None)
        return {"events": [] if event is None else [event], "done": event is None}

    def stream_close(arguments, cancellation):
        streams.pop(arguments["request_id"]).close()

    server = HttpServer(
        [
            Tool("run", "Answer POST /run.", "prompt: string", run),
            Tool("stream", "Open the stream of GET /stream.", "request_id: string, prompt: string", stream_open),
            Tool("stream_next", "Pull the next event of GET /stream.", "request_id: string", stream_next),
            Tool("stream_close", "Close the stream of GET /stream.", "request_id: string", stream_close),
        ],
        host="127.0.0.1",
        port=0,
    )
    port = server.start().port

    try:
        async with httpx.AsyncClient(base_url=f"http://127.0.0.1:{port}", timeout=15.0) as http:
            # 1. Health check
            health_resp = await http.get("/health")
            health_resp.raise_for_status()
            health = json.dumps(health_resp.json(), sort_keys=True, separators=(",", ":"))
            print(f"1. GET /health -> Status {health_resp.status_code}: {health}")

            # 2. Synchronous run endpoint
            run_resp = await http.post("/run", json={"prompt": "What is 15 * 8?"})
            run_resp.raise_for_status()
            run_data = run_resp.json()
            print(f"2. POST /run -> Status {run_resp.status_code}")
            print(f"   Output: {run_data.get('content')}")
            print(f"   Trace recorded: {str(bool(run_data.get('trace_id'))).lower()}")

            # 3. Server-Sent Events (SSE) streaming endpoint
            async with http.stream("GET", "/stream?prompt=Say+hello+in+French") as sse_resp:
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
        server.stop()
        server.close()


async def main():
    print("=== Example 09: Streaming & HTTP/SSE Server ===")
    await demo_in_process_streaming()
    await demo_native_http_server()


if __name__ == "__main__":
    asyncio.run(main())
