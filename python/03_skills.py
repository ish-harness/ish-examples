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

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    HostSubagent,
    HostSubagentDescriptor,
    HostTool,
    IshClient,
    MemoryAgentToolsRequest,
    MemoryCreateRequest,
    MemoryGetRequest,
    MemoryPromptRequest,
    MemoryStore,
    MemoryStoreRequest,
    ModelHandler,
    ModelResponse,
    SkillCatalog,
    SkillsActivateRequest,
    SkillsAddSearchPathRequest,
    SkillsCreateRequest,
    SkillsGetRequest,
    SkillsListFilesRequest,
    SkillsListRequest,
    SkillsPromptRequest,
    SkillsReadReferenceRequest,
    ToolCall,
    ToolDescriptor,
    ToolHandler,
)


async def main():
    print("=== Example 03: Progressive Skills ===")
    client = await IshClient.open_async(ClientOptions())

    # 1. Discover skills adhering to agentskills.io from disk
    skills_dir = Path(__file__).parent / "skills"
    registry = await SkillCatalog.create_async(client, SkillsCreateRequest())
    await registry.add_search_path_async(SkillsAddSearchPathRequest(path=str(skills_dir)))

    loaded = (await registry.list_async(SkillsListRequest())).skills or []
    print(f"1. Discovered {len(loaded)} skills:")
    for name, description in loaded:
        print(f"   - {name}: {description}")

    # 2. Level 1 Progressive Disclosure: Render system prompt catalog
    print("2. Level 1 catalog prompt:")
    print((await registry.get_catalog_prompt_async(SkillsPromptRequest())).prompt)

    # 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    review_dir = str(skills_dir / "code-review")
    review_content = (await registry.get_async(SkillsGetRequest(name="code-review"))).content or ""
    print("3. Level 2 instructions preview for code-review:")
    print(review_content[:160])

    # 4. Level 3 Progressive Disclosure: References & Script Resources
    refs = (await registry.list_files_async(SkillsListFilesRequest(skill_dir=review_dir, subdir="references"))).files or []
    print(f"4. Level 3 references for code-review: {json.dumps(refs)}")
    checklist = (await registry.read_reference_async(SkillsReadReferenceRequest(
        skill_dir=review_dir, skill_name="code-review", relative_path=refs[0]))).content or ""
    print(f"   {refs[0]} preview:")
    print(checklist[:180])
    scripts = (await registry.list_files_async(SkillsListFilesRequest(
        skill_dir=str(skills_dir / "data-analyst"), subdir="scripts"))).files or []
    print(f"   Level 3 scripts for data-analyst: {json.dumps(scripts)}")

    # 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
    async def run_static_analysis(name, arguments, cancellation):
        return f"Static analysis for {arguments['file_path']}: 0 warnings, syntax valid."

    async def security_audit(name, arguments, cancellation):
        return "Security audit pass: No injection or buffer vulnerabilities detected."

    static_analysis = HostTool(
        descriptor=ToolDescriptor(
            name="run_static_analysis",
            description="Run AST analysis on source code.",
            parameters={
                "type": "object",
                "properties": {"file_path": {"type": "string"}},
                "required": ["file_path"],
            },
        ),
        handler=ToolHandler.asynchronous(run_static_analysis),
    )
    sec_analyst = HostSubagent(
        descriptor=HostSubagentDescriptor(
            name="security_analyst",
            description="Autonomous subagent for deep security analysis.",
        ),
        handler=ToolHandler.asynchronous(security_audit),
    )

    # MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
    memory = await MemoryStore.create_async(client, MemoryCreateRequest())
    await memory.store_async(MemoryStoreRequest(
        key="review_policy", content="All pull requests must verify security invariants."))
    active_review = await registry.activate_async(SkillsActivateRequest(name="code-review"))
    memory_prompt = (await memory.get_system_prompt_block_async(MemoryPromptRequest())).prompt_block
    instructions = "\n\n".join(part for part in (active_review.content, memory_prompt) if part)
    memory_tools = (await memory.agent_tools_async(MemoryAgentToolsRequest())).tools

    replies = iter([
        ModelResponse(tool_calls=[
            ToolCall(id="call_1", name="run_static_analysis", arguments={"file_path": "src/main.py"}),
            ToolCall(id="call_2", name="task", arguments={"subagent_name": "security_analyst", "prompt": "Audit src/main.py"}),
        ]),
        ModelResponse(content="Review complete: static analysis is clean and the security audit found no issues."),
    ])

    async def reply(request, chunks, cancellation):
        return next(replies)

    request = AgentRunRequest(
        agent_name="lead_reviewer",
        system_prompt=instructions,
        user_prompt="Review src/main.py using the code-review skill.",
        tools=memory_tools,
    )
    handlers = AgentHandlers(
        tools=[static_analysis],
        host_subagents=[sec_analyst],
        model=ModelHandler.asynchronous(reply),
    )

    print("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory")
    result = await client.agent_run_async(request, handlers)
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    recalled = (await memory.get_async(MemoryGetRequest(key="review_policy"))).value
    print(f"   Memory lookup result: {recalled}")

    await memory.close_async()
    await registry.close_async()
    await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
