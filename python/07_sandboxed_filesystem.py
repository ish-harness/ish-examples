"""Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.

Demonstrates:
- A bounded Sandbox that prevents path traversal attacks
- Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
- An agent that drives those tools through a scripted host model
- In-process mathematical and data-transformation evaluation (CodeEvaluator)
- Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    CodeEvaluator,
    IshClient,
    ModelHandler,
    ModelResponse,
    PermissionRule,
    PermissionsCheckRequest,
    PermissionsCreateRequest,
    PermissionsManager,
    Sandbox,
    SandboxCreateRequest,
    SandboxDeleteRequest,
    SandboxEditFileRequest,
    SandboxEvalExpressionRequest,
    SandboxGlobRequest,
    SandboxGrepRequest,
    SandboxLsRequest,
    SandboxReadFileRequest,
    SandboxToolsRequest,
    SandboxWriteFileRequest,
    ToolCall,
)


def scripted(*responses: ModelResponse) -> ModelHandler:
    replies = iter(responses)

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


async def main(sandbox_dir: Path):
    print("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")
    client = await IshClient.open_async(ClientOptions())

    # 1. Create the sandbox and retrieve its tools
    sandbox = await Sandbox.create_async(client, SandboxCreateRequest(root_dir=str(sandbox_dir)))
    fs_tools = (await sandbox.agent_tools_async(SandboxToolsRequest())).tools or []
    print(f"1. Loaded {len(fs_tools)} filesystem tools: {', '.join(item.name or '' for item in fs_tools)}")

    # 2. Write and Read a file
    print("2. Writing 'config.json' inside sandbox:")
    written = await sandbox.write_file_async(SandboxWriteFileRequest(
        path="config.json", content='{"app": "ish-harness", "port": 8080, "debug": true}'))
    print(f"   {written.output}")

    print("3. Reading 'config.json':")
    print(f"   {(await sandbox.read_file_async(SandboxReadFileRequest(path='config.json'))).output}")

    # 4. Edit file using exact replacement
    print("4. Editing 'config.json' (changing port to 9090):")
    edited = await sandbox.edit_file_async(SandboxEditFileRequest(
        path="config.json", target='"port": 8080', replacement='"port": 9090'))
    print(f"   {edited.output}")

    # 5. List directory contents
    print("5. Listing directory:")
    print(f"   {(await sandbox.list_async(SandboxLsRequest(path='.'))).output}")

    # 6. Pattern search with glob and grep
    print("6. Searching for files with glob and grep:")
    print(f"   glob(*.json) -> {(await sandbox.glob_async(SandboxGlobRequest(pattern='*.json'))).output}")
    print(f"   grep(9090) -> {(await sandbox.grep_async(SandboxGrepRequest(query='9090'))).output}")

    # 7. Path traversal is refused by the sandbox
    print("7. Path traversal attempt on '../../etc/passwd':")
    try:
        await sandbox.read_file_async(SandboxReadFileRequest(path="../../etc/passwd"))
        print("   NOT BLOCKED")
    except Exception:
        print("   Blocked: the sandbox refused a path outside its root.")

    # 8. An agent drives the same tools through a scripted host model
    print("8. Agent using the filesystem tools:")
    request = AgentRunRequest(
        agent_name="file_assistant",
        system_prompt="You manage files inside the sandbox.",
        user_prompt="Save a note and read it back.",
        tools=fs_tools,
    )
    handlers = AgentHandlers(model=scripted(
        ModelResponse(tool_calls=[ToolCall(id="call_1", name="write_file", arguments={"path": "notes.txt", "content": "Written by the agent."})]),
        ModelResponse(tool_calls=[ToolCall(id="call_2", name="read_file", arguments={"path": "notes.txt"})]),
        ModelResponse(content="I saved and re-read notes.txt."),
    ))
    result = await client.agent_run_async(request, handlers)
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    print(f"   notes.txt -> {(await sandbox.read_file_async(SandboxReadFileRequest(path='notes.txt'))).output}")

    # 9. In-process evaluation
    print("9. In-process code evaluation with CodeEvaluator:")
    evaluator = CodeEvaluator(client)
    evaluated = await evaluator.eval_code_async(
        SandboxEvalExpressionRequest(code="sum([x**2 for x in range(1, 11)])"))
    await evaluator.close_async()
    print(f"   eval('sum([x**2 for x in range(1, 11)])') -> {evaluated.output}")

    # 10. Declarative Permission Rules
    print("10. Testing declarative permission enforcement:")
    permissions = await PermissionsManager.create_async(client, PermissionsCreateRequest(rules=[
        PermissionRule(paths=[".env*", "secrets/**"], operations=["*"], mode="deny"),
        PermissionRule(paths=["*.json"], operations=["read", "write"], mode="allow"),
    ]))
    allowed = str((await permissions.explain_async(PermissionsCheckRequest(operation="read", path="config.json"))).allowed).lower()
    denied = str((await permissions.explain_async(PermissionsCheckRequest(operation="read", path=".env.secret"))).allowed).lower()
    print(f"   Check read on 'config.json': allowed={allowed}")
    print(f"   Check read on '.env.secret': allowed={denied}")
    await permissions.close_async()

    # 11. Delete file
    print("11. Deleting 'config.json' inside sandbox:")
    print(f"   {(await sandbox.delete_async(SandboxDeleteRequest(path='config.json'))).output}")
    await sandbox.close_async()
    await client.close_async()


if __name__ == "__main__":
    with TemporaryDirectory(prefix="ish-sandbox-demo-") as directory:
        asyncio.run(main(Path(directory).resolve()))
