"""Example 03: Progressive Disclosure Skills (agentskills.io Specification).

Demonstrates:
- Discovery of skills in the agentskills.io format
- Level 1: System prompt catalog with name and description
- Level 2: On-demand instruction inspection through Rust SkillCatalog operations
- Level 3: Reference files and script resources listed by the Rust catalog
- Composing the loaded instructions with a host tool, a host subagent and scoped memory
  on an agent that runs offline against a scripted host model
"""
import asyncio
import json
from pathlib import Path
from ish import Agent, AgentRequest, HostModelProvider, MemoryStore, ModelResponse, SkillCatalog, Subagent, ToolCall, tool


async def main():
    print("=== Example 03: Progressive Skills ===")

    # 1. Discover skills adhering to agentskills.io from disk
    skills_dir = Path(__file__).parent / "skills"
    registry = SkillCatalog()
    registry.add_search_path(path=str(skills_dir))

    loaded = registry.list()
    print(f"1. Discovered {len(loaded)} skills:")
    for name, description in loaded:
        print(f"   - {name}: {description}")

    # 2. Level 1 Progressive Disclosure: Render system prompt catalog
    print("2. Level 1 catalog prompt:")
    print(registry.get_catalog_prompt())

    # 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    review_dir = str(skills_dir / "code-review")
    review_content = registry.get("code-review")
    print("3. Level 2 instructions preview for code-review:")
    print(review_content[:160])

    # 4. Level 3 Progressive Disclosure: References & Script Resources
    refs = registry.list_files(skill_dir=review_dir, subdir="references")
    print(f"4. Level 3 references for code-review: {json.dumps(refs)}")
    checklist = registry.read_reference(skill_dir=review_dir, skill_name="code-review", relative_path=refs[0])
    print(f"   {refs[0]} preview:")
    print(checklist[:180])
    scripts = registry.list_files(skill_dir=str(skills_dir / "data-analyst"), subdir="scripts")
    print(f"   Level 3 scripts for data-analyst: {json.dumps(scripts)}")

    # 5. Compose the loaded skill with the shared Agent inputs
    @tool(name="run_static_analysis", description="Run AST analysis on source code.")
    async def run_static_analysis(file_path: str) -> str:
        return f"Static analysis for {file_path}: 0 warnings, syntax valid."

    async def security_audit_fn(code_snippet: str) -> str:
        return "Security audit pass: No injection or buffer vulnerabilities detected."

    sec_analyst = Subagent(
        security_audit_fn,
        name="security_analyst",
        description="Autonomous subagent for deep security analysis.",
    )

    # MemoryStore remains a direct Rust-backed API. Attach its Rust-generated
    # prompt and tools explicitly through the common Agent fields.
    memory = MemoryStore()
    memory.store("review_policy", "All pull requests must verify security invariants.")
    active_review = registry.activate("code-review")
    instructions = "\n\n".join(
        part for part in (active_review.content, memory.get_system_prompt_block()) if part
    )

    replies = iter([
        ModelResponse(tool_calls=[
            ToolCall(name="run_static_analysis", arguments={"file_path": "src/main.py"}),
            ToolCall(name="task", arguments={"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
        ]),
        ModelResponse(content="Review complete: static analysis is clean and the security audit found no issues."),
    ])
    agent = Agent(request=AgentRequest(
        agent_name="lead_reviewer",
        model_provider=HostModelProvider(lambda _request: next(replies)),
        tools=[run_static_analysis, *memory.agent_tools()],
        subagents=[sec_analyst],
        instructions=instructions,
    ))

    print("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
    result = await agent.run_async("Review src/main.py using the code-review skill.")
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    print(f"   Memory lookup result: {memory.get('review_policy')}")

    memory.close()
    registry.close()


if __name__ == "__main__":
    asyncio.run(main())
