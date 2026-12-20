"""Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).

Demonstrates:
- Memory with multi-scope isolation (user, agent, thread, global)
- Rust-backed scoped memories available for the lifetime of the object
- Autonomous LLM memory tools: persist_memory and recall_memory, which Rust adds to an Agent given
  the memory member, driven by a scripted host model (async_model_handler)
- AGENTS.md parsing and automated pitfall recording with AgentsMd (https://agents.md open standard)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Agent, AgentsMd, Memory

# The tools Rust adds to an agent given a Memory (the catalog of the internal memory.agent_tools operation).
MEMORY_TOOLS = ("recall_memory", "persist_memory")


def scripted(*responses):
    replies = iter(responses)

    async def reply(request, chunks):
        return next(replies)

    return reply


async def demo_scoped_memory():
    print("=== Example 06: Scoped Memory & AGENTS.md ===")
    print("PART 1: Rust-backed Scoped In-Memory Store")

    # Memory is process-local. Use a separate durable workflow or
    # application storage layer when memories must survive process restarts.
    store = Memory()

    # 1. Store memories across different scopes
    for key, content, scope in (
        ("user_name", "Dr. Eleanor Vance", "user"),
        ("preferred_format", "Bullet points with LaTeX math", "user"),
        ("db_host", "prod-cluster.internal:5432", "global"),
        ("session_context", "Debugging memory leak in worker pool", "thread"),
    ):
        store.store(key, content, scope=scope)
    print("1. Stored memories in the Rust-backed scoped store.")

    # 2. Retrieve memories by key
    print("2. Direct memory recall by key:")
    for key in ("user_name", "preferred_format"):
        value = store.get(key, scope="user")
        print(f"   user:{key} -> '{value}'")

    # 3. Substring search across all scopes
    print("3. Substring search across all scopes:")
    for r in store.search("cluster").results or []:
        print(f"   Found [{(r.scope or '').upper()}] {r.key} = {r.content}")

    # 4. Give the memory to the agent: Rust adds its prompt block and its tools; a scripted model uses the tools.
    print("4. Attaching Rust-generated memory instructions and tools explicitly:")
    print(f"   Agent tools: {', '.join(MEMORY_TOOLS)}")
    prompt = "What is my preferred output format?"
    agent = Agent(
        name="memory_assistant",
        instructions="You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
        memory=store,
        async_model_handler=scripted(
            {"tool_calls": [
                {"id": "call_1", "name": "recall_memory", "arguments": {"query": "preferred_format", "scope": "user"}},
                {"id": "call_2", "name": "persist_memory", "arguments": {"key": "last_question", "content": "Asked for the preferred output format", "scope": "thread"}},
            ]},
            {"content": "Your preferred output format is bullet points with LaTeX math."},
        ),
    )
    print(f"   User: {prompt}")
    result = await agent.run_async(prompt)
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    persisted = store.get("last_question", scope="thread")
    print(f"   Memory persisted by the agent: {persisted}")
    store.close()


async def demo_agents_md(directory: Path):
    print("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")

    demo_agents_file = directory / "AGENTS.md"

    # Write initial conventions
    with demo_agents_file.open("w", encoding="utf-8") as f:
        f.write("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")

    repo_mem = AgentsMd(path=str(demo_agents_file))
    print("1. Initial Loaded AGENTS.md:")
    print(repo_mem.load())

    # Record newly learned pitfall
    print("2. Recording new pitfall observed during execution...")
    repo_mem.append_pitfall(
        "Never mutate shared dictionary in place during concurrent coroutines.",
        context="Worker pool race condition",
    )

    print("3. Updated AGENTS.md with Pitfalls Section:")
    print(repo_mem.load())
    repo_mem.close()


async def main():
    await demo_scoped_memory()
    with TemporaryDirectory(prefix="ish-memory-demo-") as directory:
        await demo_agents_md(Path(directory))


if __name__ == "__main__":
    asyncio.run(main())
