"""Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).

Demonstrates:
- MemoryStore with multi-scope isolation (user, agent, thread, global)
- Rust-backed scoped memories available for the lifetime of the store
- Autonomous LLM memory tools: persist_memory and recall_memory, driven by a scripted host model
- AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import (
    AgentHandlers,
    AgentRunRequest,
    AgentsMdAppendPitfallRequest,
    AgentsMdCreateRequest,
    AgentsMdLoadRequest,
    AgentsMdMemory,
    ClientOptions,
    IshClient,
    MemoryAgentToolsRequest,
    MemoryCreateRequest,
    MemoryGetRequest,
    MemoryPromptRequest,
    MemorySearchRequest,
    MemoryStore,
    MemoryStoreRequest,
    ModelHandler,
    ModelResponse,
    ToolCall,
)


def scripted(*responses: ModelResponse) -> ModelHandler:
    replies = iter(responses)

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


async def demo_scoped_memory(client: IshClient):
    print("=== Example 06: Scoped Memory & AGENTS.md ===")
    print("PART 1: Rust-backed Scoped In-Memory Store")

    # MemoryStore is process-local. Use a separate durable workflow or
    # application storage layer when memories must survive process restarts.
    store = await MemoryStore.create_async(client, MemoryCreateRequest())

    # 1. Store memories across different scopes
    for key, content, scope in (
        ("user_name", "Dr. Eleanor Vance", "user"),
        ("preferred_format", "Bullet points with LaTeX math", "user"),
        ("db_host", "prod-cluster.internal:5432", "global"),
        ("session_context", "Debugging memory leak in worker pool", "thread"),
    ):
        await store.store_async(MemoryStoreRequest(key=key, content=content, scope=scope))
    print("1. Stored memories in the Rust-backed scoped store.")

    # 2. Retrieve memories by key
    print("2. Direct memory recall by key:")
    for key in ("user_name", "preferred_format"):
        value = (await store.get_async(MemoryGetRequest(key=key, scope="user"))).value
        print(f"   user:{key} -> '{value}'")

    # 3. Substring search across all scopes
    print("3. Substring search across all scopes:")
    for r in (await store.search_async(MemorySearchRequest(query="cluster"))).results or []:
        print(f"   Found [{(r.scope or '').upper()}] {r.key} = {r.content}")

    # 4. Integrate memory through the request fields; a scripted model uses the memory tools
    print("4. Attaching Rust-generated memory instructions and tools explicitly:")
    tools = (await store.agent_tools_async(MemoryAgentToolsRequest())).tools or []
    print(f"   Agent tools: {', '.join(item.name or '' for item in tools)}")
    prompt_block = (await store.get_system_prompt_block_async(MemoryPromptRequest())).prompt_block
    prompt = "What is my preferred output format?"
    request = AgentRunRequest(
        agent_name="memory_assistant",
        system_prompt="\n\n".join(
            part
            for part in (
                "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                prompt_block,
            )
            if part
        ),
        user_prompt=prompt,
        tools=tools,
    )
    handlers = AgentHandlers(model=scripted(
        ModelResponse(tool_calls=[
            ToolCall(id="call_1", name="recall_memory", arguments={"query": "preferred_format", "scope": "user"}),
            ToolCall(id="call_2", name="persist_memory", arguments={"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
        ]),
        ModelResponse(content="Your preferred output format is bullet points with LaTeX math."),
    ))
    print(f"   User: {prompt}")
    result = await client.agent_run_async(request, handlers)
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    persisted = (await store.get_async(MemoryGetRequest(key="last_question", scope="thread"))).value
    print(f"   Memory persisted by the agent: {persisted}")
    await store.close_async()


async def demo_agents_md(client: IshClient, directory: Path):
    print("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")

    demo_agents_file = directory / "AGENTS.md"

    # Write initial conventions
    with demo_agents_file.open("w", encoding="utf-8") as f:
        f.write("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")

    repo_mem = await AgentsMdMemory.create_async(client, AgentsMdCreateRequest(path=str(demo_agents_file)))
    print("1. Initial Loaded AGENTS.md:")
    print((await repo_mem.load_async(AgentsMdLoadRequest())).content)

    # Record newly learned pitfall
    print("2. Recording new pitfall observed during execution...")
    await repo_mem.append_pitfall_async(AgentsMdAppendPitfallRequest(
        pitfall="Never mutate shared dictionary in place during concurrent coroutines.",
        context="Worker pool race condition",
    ))

    print("3. Updated AGENTS.md with Pitfalls Section:")
    print((await repo_mem.load_async(AgentsMdLoadRequest())).content)
    await repo_mem.close_async()


async def main():
    client = await IshClient.open_async(ClientOptions())
    try:
        await demo_scoped_memory(client)
        with TemporaryDirectory(prefix="ish-memory-demo-") as directory:
            await demo_agents_md(client, Path(directory))
    finally:
        await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
