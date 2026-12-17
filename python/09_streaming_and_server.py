"""Example 09: Real-Time Streaming & Zero-Dependency HTTP/SSE Server.

Demonstrates:
- In-process real-time token and tool event streaming through an AgentStream
- Native HTTP & SSE API server (AgentHttpServer over the Rust HTTP server)
- Making client requests to GET /health, POST /run, and GET /stream (SSE)
- A scripted host model, so it runs offline
"""
import asyncio
import json

import httpx

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    HostTool,
    HttpServerAddressRequest,
    HttpServerOpenRequest,
    HttpServerOptions,
    ServerHandler,
    HttpServerStartRequest,
    HttpServerStopRequest,
    IshClient,
    ModelHandler,
    ModelResponse,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)


# 1. Custom tool (a stream and the HTTP server call blocking handlers)
def get_system_load(name, arguments, cancellation):
    return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42"


SYSTEM_LOAD_TOOL = HostTool(
    descriptor=ToolDescriptor(
        name="get_system_load",
        description="Check current system CPU and memory load.",
        parameters={"type": "object", "properties": {}},
    ),
    handler=ToolHandler.blocking(get_system_load),
)


def scripted_model() -> ModelHandler:
    replies = iter([
        ModelResponse(tool_calls=[ToolCall(id="call_1", name="get_system_load", arguments={})]),
        ModelResponse(content="CPU load is 18.4% and memory use is 6.2GB of 32GB."),
        ModelResponse(content="15 * 8 is 120."),
        ModelResponse(content="Bonjour !"),
    ])

    def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.blocking(reply)


HANDLERS = AgentHandlers(tools=[SYSTEM_LOAD_TOOL], model=scripted_model())


def agent_request(prompt: str) -> AgentRunRequest:
    return AgentRunRequest(
        agent_name="stream_demo_agent",
        system_prompt="You are a real-time system monitoring assistant.",
        user_prompt=prompt,
    )


async def demo_in_process_streaming(client: IshClient):
    print("PART 1: In-Process Real-Time Event Streaming")

    prompt = "Check current system load and summarize in 2 sentences."
    print(f"User: {prompt}")

    token_count = 0
    async with client.agent_stream(agent_request(prompt), HANDLERS) as stream:
        async for event in stream:
            if event.event_type == "token":
                print(f"   Event: token {event.data}")
                token_count += 1
            elif event.event_type in ("tool_start", "tool_end"):
                print(f"   Event: {event.event_type} {(event.data or {}).get('name')}")
            elif event.event_type == "done":
                print("   Event: done")
    print(f"   Streamed {token_count} token chunks.")


async def demo_native_http_server(client: IshClient):
    print("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)")

    streams = {}

    # The server calls these handlers: run answers POST /run, stream/stream_next/stream_close
    # feed GET /stream one event at a time.
    def run(name, arguments, cancellation):
        result = client.agent_run(agent_request(arguments["prompt"]), HANDLERS)
        return {"content": result.content, "trace_id": result.trace_id}

    def stream_open(name, arguments, cancellation):
        streams[arguments["request_id"]] = client.agent_stream(agent_request(arguments["prompt"]), HANDLERS)

    def stream_next(name, arguments, cancellation):
        event = next(streams[arguments["request_id"]], None)
        return {"events": [] if event is None else [event], "done": event is None}

    def stream_close(name, arguments, cancellation):
        streams.pop(arguments["request_id"]).close()

    server = await client.open_http_server_async(
        HttpServerOpenRequest(
            handlers=[ServerHandler(ServerHandler.RUN), ServerHandler(ServerHandler.STREAM)],
            options=HttpServerOptions(host="127.0.0.1", port=0),
        ),
        {
            "run": ToolHandler.blocking(run),
            "stream": ToolHandler.blocking(stream_open),
            "stream_next": ToolHandler.blocking(stream_next),
            "stream_close": ToolHandler.blocking(stream_close),
        },
    )
    port = (await server.start_async(HttpServerStartRequest())).port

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
        await server.stop_async(HttpServerStopRequest())
        await server.close_async()


async def main():
    print("=== Example 09: Streaming & HTTP/SSE Server ===")
    client = await IshClient.open_async(ClientOptions())
    try:
        await demo_in_process_streaming(client)
        await demo_native_http_server(client)
    finally:
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
