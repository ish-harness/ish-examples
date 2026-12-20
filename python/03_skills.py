"""Example 03: Progressive Disclosure Skills (agentskills.io Specification).

Demonstrates:
- Discovery of skills in the agentskills.io format with Skills.add_search_path
- Level 1: System prompt catalog with name and description (Skills.prompt_text)
- Level 2: On-demand instruction inspection through Rust Skills operations (Skills.get)
- Level 3: Reference files and script resources listed by the Rust catalog (Skills.files, Skills.read_reference)
- Composing the activated skill with an AsyncTool, an AsyncSubagent and a Memory object
  on an Agent that runs offline against a scripted host model (async_model_handler)
"""
import asyncio
import json
from pathlib import Path

from ish import Agent, AsyncSubagent, AsyncTool, Memory, Skills


async def main():
    print("=== Example 03: Progressive Skills ===")

    # 1. Discover skills adhering to agentskills.io from disk
    skills_dir = Path(__file__).parent / "skills"
    registry = Skills()
    registry.add_search_path(str(skills_dir))

    loaded = registry.list().skills or []
    print(f"1. Discovered {len(loaded)} skills:")
    for name, description in loaded:
        print(f"   - {name}: {description}")

    # 2. Level 1 Progressive Disclosure: Render system prompt catalog
    print("2. Level 1 catalog prompt:")
    print(registry.prompt_text())

    # 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    review_dir = str(skills_dir / "code-review")
    review_content = registry.get("code-review").content or ""
    print("3. Level 2 instructions preview for code-review:")
    print(review_content[:160])

    # 4. Level 3 Progressive Disclosure: References & Script Resources
    refs = registry.files(review_dir, subdir="references")
    print(f"4. Level 3 references for code-review: {json.dumps(refs)}")
    checklist = registry.read_reference(review_dir, "code-review", refs[0])
    print(f"   {refs[0]} preview:")
    print(checklist[:180])
    scripts = registry.files(str(skills_dir / "data-analyst"), subdir="scripts")
    print(f"   Level 3 scripts for data-analyst: {json.dumps(scripts)}")

    # 5. Compose the loaded skill with a tool, a subagent and scoped memory
    async def run_static_analysis(arguments, cancellation):
        return f"Static analysis for {arguments['file_path']}: 0 warnings, syntax valid."

    async def security_audit(arguments, cancellation):
        return "Security audit pass: No injection or buffer vulnerabilities detected."

    static_analysis = AsyncTool(
        "run_static_analysis", "Run AST analysis on source code.", "file_path: string", run_static_analysis)
    sec_analyst = AsyncSubagent(
        "security_analyst", "Autonomous subagent for deep security analysis.", security_audit)

    # Memory is a Rust-backed object: given to the agent, Rust adds its prompt block and its tools.
    memory = Memory()
    memory.store("review_policy", "All pull requests must verify security invariants.")
    active_review = registry.activate("code-review")

    replies = iter([
        {"tool_calls": [
            {"id": "call_1", "name": "run_static_analysis", "arguments": {"file_path": "src/main.py"}},
            {"id": "call_2", "name": "task", "arguments": {"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}},
        ]},
        {"content": "Review complete: static analysis is clean and the security audit found no issues."},
    ])

    async def reply(request, chunks):
        return next(replies)

    agent = Agent(
        name="lead_reviewer",
        instructions=active_review.content,
        tools=[static_analysis],
        subagents=[sec_analyst],
        memory=memory,
        async_model_handler=reply,
    )

    print("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
    result = await agent.run_async("Review src/main.py using the code-review skill.")
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    recalled = memory.get("review_policy")
    print(f"   Memory lookup result: {recalled}")

    memory.close()
    registry.close()


if __name__ == "__main__":
    asyncio.run(main())
