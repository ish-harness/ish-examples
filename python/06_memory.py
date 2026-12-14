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
from ish import Agent, AgentRequest, AgentsMdMemory, HostModelProvider, MemoryStore, ModelResponse, ToolCall


def scripted(*responses: ModelResponse) -> HostModelProvider:
    replies = iter(responses)
    return HostModelProvider(lambda _request: next(replies))


async def demo_scoped_memory():
    print("=== Example 06: Scoped Memory & AGENTS.md ===")
    print("PART 1: Rust-backed Scoped In-Memory Store")

    # MemoryStore is process-local. Use a separate durable workflow or
    # application storage layer when memories must survive process restarts.
    store = MemoryStore()

    # 1. Store memories across different scopes
    store.store(key="user_name", content="Dr. Eleanor Vance", scope="user")
    store.store(key="preferred_format", content="Bullet points with LaTeX math", scope="user")
    store.store(key="db_host", content="prod-cluster.internal:5432", scope="global")
    store.store(key="session_context", content="Debugging memory leak in worker pool", scope="thread")
    print("1. Stored memories in the Rust-backed scoped store.")

    # 2. Retrieve memories by key
    print("2. Direct memory recall by key:")
    print(f"   user:user_name -> '{store.get('user_name', scope='user')}'")
    print(f"   user:preferred_format -> '{store.get('preferred_format', scope='user')}'")

    # 3. Substring search across all scopes
    print("3. Substring search across all scopes:")
    for r in store.search("cluster")["results"]:
        print(f"   Found [{r['scope'].upper()}] {r['key']} = {r['content']}")

    # 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
    print("4. Attaching Rust-generated memory instructions and tools explicitly:")
    tools = store.agent_tools()
    print(f"   Agent tools: {', '.join(item.name for item in tools)}")
    agent = Agent(request=AgentRequest(
        agent_name="memory_assistant",
        model_provider=scripted(
            ModelResponse(tool_calls=[
                ToolCall(name="recall_memory", arguments={"query": "preferred_format", "scope": "user"}),
                ToolCall(name="persist_memory", arguments={"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}),
            ]),
            ModelResponse(content="Your preferred output format is bullet points with LaTeX math."),
        ),
        instructions="\n\n".join(
            part
            for part in (
                "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                store.get_system_prompt_block(),
            )
            if part
        ),
        tools=tools,
    ))
    prompt = "What is my preferred output format?"
    print(f"   User: {prompt}")
    result = await agent.run_async(prompt)
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    print(f"   Memory persisted by the agent: {store.get('last_question', scope='thread')}")
    store.close()


def demo_agents_md(directory: Path):
    print("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")

    demo_agents_file = directory / "AGENTS.md"

    # Write initial conventions
    with demo_agents_file.open("w", encoding="utf-8") as f:
        f.write("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")

    repo_mem = AgentsMdMemory(path=str(demo_agents_file))
    print("1. Initial Loaded AGENTS.md:")
    print(repo_mem.load())

    # Record newly learned pitfall
    print("2. Recording new pitfall observed during execution...")
    repo_mem.append_pitfall(
        pitfall="Never mutate shared dictionary in place during concurrent coroutines.",
        context="Worker pool race condition",
    )

    print("3. Updated AGENTS.md with Pitfalls Section:")
    print(repo_mem.load())


async def main():
    await demo_scoped_memory()
    with TemporaryDirectory(prefix="ish-memory-demo-") as directory:
        demo_agents_md(Path(directory))


if __name__ == "__main__":
    asyncio.run(main())
