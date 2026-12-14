"""Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.

Demonstrates:
- Bounded LocalSandbox preventing path traversal attacks
- 8 built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
- An Agent that drives those tools through a scripted host model
- CodeEvaluator for in-process mathematical and data-transformation evaluation (the eval_code tool)
- Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory
from ish import (
    Agent,
    AgentRequest,
    CodeEvaluator,
    HostModelProvider,
    LocalSandbox,
    ModelResponse,
    PermissionsManager,
    ToolCall,
    filesystem_tools,
)


def scripted(*responses: ModelResponse) -> HostModelProvider:
    replies = iter(responses)
    return HostModelProvider(lambda _request: next(replies))


async def main(sandbox_dir: Path):
    print("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")

    # 1. Instantiate the sandbox and retrieve its 8 tools
    sandbox = LocalSandbox(root_dir=sandbox_dir)
    fs_tools = filesystem_tools(sandbox).tools
    print(f"1. Loaded {len(fs_tools)} filesystem tools: {', '.join(item.name for item in fs_tools)}")

    # 2. Write and Read a file
    print("2. Writing 'config.json' inside sandbox:")
    print(f"   {await sandbox.write_file('config.json', '{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}')}")

    print("3. Reading 'config.json':")
    print(f"   {await sandbox.read_file('config.json')}")

    # 4. Edit file using exact replacement
    print("4. Editing 'config.json' (changing port to 9090):")
    print(f"   {await sandbox.edit_file('config.json', '\"port\": 8080', '\"port\": 9090')}")

    # 5. List directory contents
    print("5. Listing directory:")
    print(f"   {await sandbox.ls('.')}")

    # 6. Pattern search with glob and grep
    print("6. Searching for files with glob and grep:")
    print(f"   glob(*.json) -> {await sandbox.glob('*.json')}")
    print(f"   grep(9090) -> {await sandbox.grep('9090')}")

    # 7. Path traversal is refused by the sandbox
    print("7. Path traversal attempt on '../../etc/passwd':")
    try:
        await sandbox.read_file("../../etc/passwd")
        print("   NOT BLOCKED")
    except Exception:
        print("   Blocked: the sandbox refused a path outside its root.")

    # 8. An agent drives the same tools through a scripted host model
    print("8. Agent using the filesystem tools:")
    agent = Agent(request=AgentRequest(
        agent_name="file_assistant",
        model_provider=scripted(
            ModelResponse(tool_calls=[ToolCall(name="write_file", arguments={"path": "notes.txt", "content": "Written by the agent."})]),
            ModelResponse(tool_calls=[ToolCall(name="read_file", arguments={"path": "notes.txt"})]),
            ModelResponse(content="I saved and re-read notes.txt."),
        ),
        instructions="You manage files inside the sandbox.",
        tools=fs_tools,
    ))
    result = await agent.run_async("Save a note and read it back.")
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    print(f"   notes.txt -> {await sandbox.read_file('notes.txt')}")

    # 9. In-process Python evaluation
    print("9. In-process code evaluation with CodeEvaluator:")
    print(f"   eval_code('sum([x**2 for x in range(1, 11)])') -> {CodeEvaluator().eval_code('sum([x**2 for x in range(1, 11)])')}")

    # 10. Declarative Permission Rules
    print("10. Testing declarative permission enforcement:")
    permissions = [
        {"paths": [".env*", "secrets/**"], "operations": ["*"], "mode": "deny"},
        {"paths": ["*.json"], "operations": ["read", "write"], "mode": "allow"},
    ]
    perm_mgr = PermissionsManager(rules=permissions)
    allowed = str(perm_mgr.check(operation="read", path="config.json")).lower()
    denied = str(perm_mgr.check(operation="read", path=".env.secret")).lower()
    print(f"   Check read on 'config.json': allowed={allowed}")
    print(f"   Check read on '.env.secret': allowed={denied}")

    # 11. Delete file
    print("11. Deleting 'config.json' inside sandbox:")
    print(f"   {await sandbox.delete('config.json')}")
    sandbox.close()


if __name__ == "__main__":
    with TemporaryDirectory(prefix="ish-sandbox-demo-") as directory:
        asyncio.run(main(Path(directory).resolve()))
