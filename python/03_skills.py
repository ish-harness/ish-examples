"""Example 03: Progressive Disclosure Skills (agentskills.io Specification).

Demonstrates:
- Discovery of skills in the agentskills.io format
- Level 1: System prompt catalog with name and description
- Level 2: On-demand instruction inspection through Rust SkillCatalog operations
- Level 3: Reference files and script resources listed by the Rust catalog
- Shows how a caller can compose loaded instructions with tools, subagents,
  and scoped memory without SDK-specific skill mounting behavior.
"""
import asyncio
from pathlib import Path
from ish import Agent, AgentRequest, Subagent, tool, MemoryStore, SkillCatalog

async def main():
    print("=" * 75)
    print("DEMO: Progressive Disclosure Skills (agentskills.io Standard)")
    print("=" * 75)

    # 1. Discover skills adhering to agentskills.io from disk
    skills_dir = Path(__file__).parent / "skills"
    registry = SkillCatalog()
    registry.add_search_path(path=str(skills_dir))

    loaded = registry.list()
    print(f"\n1. Discovered {len(loaded)} standard skills from {skills_dir}:")
    for name, description in loaded:
        print(f"   - {name}: {description}")

    # 2. Level 1 Progressive Disclosure: Render system prompt catalog
    print("\n2. Level 1 Catalog (Rust-rendered text for caller-managed instructions):")
    print("-" * 60)
    print(registry.get_catalog_prompt())
    print("-" * 60)

    # 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    review_dir = str(skills_dir / "code-review")
    review_content = registry.get("code-review")
    print("\n3. Level 2 Inspection (Loaded through the Rust catalog):")
    print("   Skill: code-review")
    print(f"   Instructions Preview:\n   {review_content[:160]}...\n")

    # 4. Level 3 Progressive Disclosure: References & Script Resources
    refs = registry.list_files(skill_dir=review_dir, subdir="references")
    print(f"4. Level 3 References for 'code-review': {refs}")
    if refs:
        content = registry.read_reference(skill_dir=review_dir, skill_name="code-review", relative_path=refs[0])
        print(f"   Reference Content ({refs[0]}):\n{content.strip()}\n")

    scripts = registry.list_files(skill_dir=str(skills_dir / "data-analyst"), subdir="scripts")
    print(f"   Level 3 Scripts for 'data-analyst': {scripts}")
    print("   Scripts are listed as skill resources; this example does not execute them.")

    # 5. Compose the loaded skill with the shared Agent inputs
    print("\n5. Agent Setup with Explicit Instructions and Tools:")

    # Define Agent's tools
    @tool(name="run_static_analysis", description="Run AST analysis on source code.")
    async def run_static_analysis(file_path: str) -> str:
        return f"Static analysis for {file_path}: 0 warnings, syntax valid."

    # Define Agent's subagents
    async def security_audit_fn(code_snippet: str) -> str:
        return f"Security audit pass: No injection or buffer vulnerabilities detected."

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

    # Agent equipped with explicit tools, prompt instructions, and subagents.
    agent = Agent(request=AgentRequest(
        agent_name="lead_reviewer",
        tools=[run_static_analysis, *memory.agent_tools()],
        subagents=[sec_analyst],
        instructions=instructions,
    ))

    print("   Agent Name:       lead_reviewer")
    print(f"   Available Skills: {[name for name, _ in registry.list()]}")
    print("   Agent configured with the explicitly supplied tools and subagent.")

    # 6. Simulating execution: SkillCatalog handles content; Agent handles tools
    print("\n6. Simulating Model Action Sequence Guided by Skill:")
    checklist = registry.read_reference(
        skill_dir=review_dir, skill_name="code-review", relative_path="references/checklist.md"
    )
    print(f"   -> SkillCatalog loads Level 3 checklist:\n{checklist[:180]}...\n")

    # The example invokes host callbacks directly; it does not run a model.
    analysis_res = await run_static_analysis(file_path="src/main.py")
    print(f"   -> Tool callback result: {analysis_res}")

    subagent_res = await security_audit_fn("Audit src/main.py")
    print(f"   -> Subagent callback result: {subagent_res}")

    mem_res = memory.get("review_policy")
    print(f"   -> Memory lookup result: {mem_res}")

    memory.close()
    registry.close()

    print("\n" + "=" * 75)
    print("SkillCatalog operations and explicit agent composition verified.")
    print("=" * 75)

if __name__ == "__main__":
    asyncio.run(main())
