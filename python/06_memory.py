"""Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).

Demonstrates:
- MemoryStore with multi-scope isolation (user, agent, thread, global)
- Rust-backed scoped memories available for the lifetime of the store
- Autonomous LLM memory tools: persist_memory and recall_memory
- AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory
from ish import Agent, AgentsMdMemory, MemoryStore, OpenAICompatibleModel

async def demo_scoped_memory():
    print("=" * 70)
    print("PART 1: Rust-backed Scoped In-Memory Store")
    print("=" * 70)

    # MemoryStore is process-local. Use a separate durable workflow or
    # application storage layer when memories must survive process restarts.
    store = MemoryStore()

    # 2. Store memories across different scopes
    await store.store_async(key="user_name", value="Dr. Eleanor Vance", scope="user")
    await store.store_async(key="preferred_format", value="Bullet points with LaTeX math", scope="user")
    await store.store_async(key="db_host", value="prod-cluster.internal:5432", scope="global")
    await store.store_async(key="session_context", value="Debugging memory leak in worker pool", scope="thread")

    print("\n1. Stored memories in the Rust-backed scoped store.")

    # 3. Retrieve and search memories
    print("\n2. Direct memory recall by key:")
    user_name = await store.get_async("user_name", scope="user")
    fmt = await store.get_async("preferred_format", scope="user")
    print(f"   user:user_name -> '{user_name}'")
    print(f"   user:preferred_format -> '{fmt}'")

    print("\n3. Substring search across all scopes:")
    results = await store.search_async("cluster")
    for r in results:
        print(f"   Found [{r['scope'].upper()}] {r['key']} = {r['value']}")

    # 4. Integrate memory into an Agent
    print("\n4. Equipping Agent with autonomous memory tools via memory=store:")
    agent = Agent(
        name="memory_assistant",
        model=OpenAICompatibleModel(),
        instructions="You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
        memory=store,
    )

    prompt = "What is my preferred output format?"
    print(f"\nUser: {prompt}")
    res = await agent.run(prompt)
    print(f"Agent:\n{res.content}\n")

def demo_agents_md(directory: Path):
    print("=" * 70)
    print("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")
    print("=" * 70)

    demo_agents_file = directory / "AGENTS.md"

    # Write initial conventions
    with demo_agents_file.open("w", encoding="utf-8") as f:
        f.write("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")

    repo_mem = AgentsMdMemory(file_path=str(demo_agents_file))
    print("\n1. Initial Loaded AGENTS.md:")
    print(repo_mem.load())

    # Record newly learned pitfall
    print("\n2. Recording new pitfall observed during execution...")
    repo_mem.append_pitfall(
        pitfall="Never mutate shared dictionary in place during concurrent coroutines.",
        context="Worker pool race condition",
    )

    print("\n3. Updated AGENTS.md with Pitfalls Section:")
    print(repo_mem.load())

    print("\n4. Rendered System Prompt Block:")
    print(repo_mem.get_system_prompt_block())

async def main():
    await demo_scoped_memory()
    with TemporaryDirectory(prefix="ish-memory-demo-") as directory:
        demo_agents_md(Path(directory))

if __name__ == "__main__":
    asyncio.run(main())
