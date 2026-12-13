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
from ish import Agent, AgentRequest, AgentsMdMemory, MemoryStore

async def demo_scoped_memory():
    print("=" * 70)
    print("PART 1: Rust-backed Scoped In-Memory Store")
    print("=" * 70)

    # MemoryStore is process-local. Use a separate durable workflow or
    # application storage layer when memories must survive process restarts.
    store = MemoryStore()

    # 2. Store memories across different scopes
    store.store(key="user_name", content="Dr. Eleanor Vance", scope="user")
    store.store(key="preferred_format", content="Bullet points with LaTeX math", scope="user")
    store.store(key="db_host", content="prod-cluster.internal:5432", scope="global")
    store.store(key="session_context", content="Debugging memory leak in worker pool", scope="thread")

    print("\n1. Stored memories in the Rust-backed scoped store.")

    # 3. Retrieve and search memories
    print("\n2. Direct memory recall by key:")
    user_name = store.get("user_name", scope="user")
    fmt = store.get("preferred_format", scope="user")
    print(f"   user:user_name -> '{user_name}'")
    print(f"   user:preferred_format -> '{fmt}'")

    print("\n3. Substring search across all scopes:")
    results = store.search("cluster")["results"]
    for r in results:
        print(f"   Found [{r['scope'].upper()}] {r['key']} = {r['content']}")

    # 4. Integrate memory through the common Agent fields
    print("\n4. Attaching Rust-generated memory instructions and tools explicitly:")
    agent = Agent(request=AgentRequest(
        agent_name="memory_assistant",
        model="gpt-4o-mini",
        instructions="\n\n".join(
            part
            for part in (
                "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                store.get_system_prompt_block(),
            )
            if part
        ),
        tools=store.agent_tools(),
    ))

    prompt = "What is my preferred output format?"
    print(f"\nUser: {prompt}")
    print("Agent tools:", [item.name for item in store.agent_tools()])
    print("The example does not call a model; run the Agent with the prompt above to use these tools.")
    store.close()

def demo_agents_md(directory: Path):
    print("=" * 70)
    print("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording")
    print("=" * 70)

    demo_agents_file = directory / "AGENTS.md"

    # Write initial conventions
    with demo_agents_file.open("w", encoding="utf-8") as f:
        f.write("# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n")

    repo_mem = AgentsMdMemory(path=str(demo_agents_file))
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

    print("\n4. Loaded AGENTS.md after the update:")
    print(repo_mem.load())

async def main():
    await demo_scoped_memory()
    with TemporaryDirectory(prefix="ish-memory-demo-") as directory:
        demo_agents_md(Path(directory))

if __name__ == "__main__":
    asyncio.run(main())
