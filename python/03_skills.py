"""Example 03: Progressive Disclosure Skills (agentskills.io Specification).

Demonstrates:
- 100% compliance with open agentskills.io standard (portable to Claude and Antigravity)
- Level 1: System prompt catalog with name and description
- Level 2: On-demand instruction inspection via read_skill tool
- Level 3: Reference files (references/checklist.md) and executable scripts (scripts/)
- Orchestrator Pattern: How the Skill playbook guides the Agent to invoke tools,
  delegate to subagents, access memory, and verify checklists.
"""
import asyncio
from pathlib import Path
from ish import Agent, Subagent, tool, MemoryStore, SkillRegistry

async def main():
    print("=" * 75)
    print("DEMO: Progressive Disclosure Skills (agentskills.io Standard)")
    print("=" * 75)

    # 1. Discover skills adhering to agentskills.io from disk
    skills_dir = Path(__file__).parent / "skills"
    registry = SkillRegistry()
    registry.add_search_path(str(skills_dir))

    loaded = registry.list_skills()
    print(f"\n1. Discovered {len(loaded)} standard skills from {skills_dir}:")
    for s in loaded:
        print(f"   - {s.name}: {s.description}")

    # 2. Level 1 Progressive Disclosure: Render system prompt catalog
    print("\n2. Level 1 Catalog (Injected into agent system prompt):")
    print("-" * 60)
    print(registry.get_catalog_prompt())
    print("-" * 60)

    # 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    review_skill = registry.get("code-review")
    print(f"\n3. Level 2 Inspection (Loaded on-demand via read_skill tool):")
    print(f"   Skill: {review_skill.name}")
    print(f"   Instructions Preview:\n   {review_skill.read_content()[:160]}...\n")

    # 4. Level 3 Progressive Disclosure: References & Executable Scripts
    refs = review_skill.list_references()
    print(f"4. Level 3 References for '{review_skill.name}': {refs}")
    if refs:
        content = review_skill.read_reference(refs[0])
        print(f"   Reference Content ({refs[0]}):\n{content.strip()}\n")

    analyst_skill = registry.get("data-analyst")
    scripts = analyst_skill.list_scripts()
    print(f"   Level 3 Scripts for '{analyst_skill.name}': {scripts}")

    # 5. The Orchestrator Pattern: Agent Execution Guided by the Skill Playbook
    print("\n5. Agent Execution Guided by the Skill Playbook:")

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

    # Define Agent's scoped memory
    memory = MemoryStore()
    memory.store("review_policy", "All pull requests must verify security invariants.")

    # Agent equipped with tools, subagents, memory, and skills registry
    agent = Agent(
        name="lead_reviewer",
        tools=[run_static_analysis],
        subagents=[sec_analyst],
        memory=memory,
        skills=registry,
        pinned_skills=["code-review"],  # Inlines instructions or uses read_skill tool
    )

    print(f"   Agent Name:       {agent.name}")
    print(f"   Available Skills: {[s.name for s in registry.list_skills()]}")
    print(f"   Agent Tools:      {list(agent.primitives.keys())}")
    print(f"   Agent Subagents:  {list(agent._subagent_map.keys())}")

    # 6. Simulating execution: Agent reads skills and orchestrates tools and subagents
    print("\n6. Simulating Model Action Sequence Guided by Skill:")

    # Agent checks the skill checklist
    skill_tool = agent.primitives["read_skill"]
    checklist_content = await skill_tool(skill_name="code-review", file_path="references/checklist.md")
    print(f"   -> Agent loads Level 3 checklist via read_skill:\n{checklist_content[:180]}...\n")

    # Agent runs static analysis tool
    analysis_res = await agent.primitives["run_static_analysis"](file_path="src/main.py")
    print(f"   -> Agent executes tool: run_static_analysis -> {analysis_res}")

    # Agent delegates security audit to subagent
    task_tool = agent.primitives["task"]
    subagent_res = await task_tool(subagent_name="security_analyst", prompt="Audit src/main.py")
    print(f"   -> Agent delegates task to subagent: security_analyst -> {subagent_res}")

    # Agent recalls policy from memory
    mem_res = await agent.primitives["recall_memory"]("review_policy")
    print(f"   -> Agent checks memory: recall_memory -> {mem_res}")

    print("\n" + "=" * 75)
    print("SUCCESS: Full agentskills.io standard with pure orchestrator pattern!")
    print("=" * 75)

if __name__ == "__main__":
    asyncio.run(main())
