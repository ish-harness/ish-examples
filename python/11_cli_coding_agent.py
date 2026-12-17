"""Example 11: Sandboxed Workspace Editing.

A coding agent reads the workspace guidelines, fixes a bug with the sandbox's
edit_file tool and verifies the result, driven by a scripted host model.
"""

import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import (
    AgentHandlers,
    AgentRunRequest,
    ClientOptions,
    IshClient,
    ModelHandler,
    ModelResponse,
    Sandbox,
    SandboxCreateRequest,
    SandboxReadFileRequest,
    SandboxToolsRequest,
    ToolCall,
)


def scripted(*responses: ModelResponse) -> ModelHandler:
    replies = iter(responses)

    async def reply(request, chunks, cancellation):
        return next(replies)

    return ModelHandler.asynchronous(reply)


async def main() -> None:
    print("=== Example 11: Sandboxed Workspace Editing ===")
    client = await IshClient.open_async(ClientOptions())
    with TemporaryDirectory(prefix="ish_python_workspace_") as temp_dir:
        workspace = Path(temp_dir).resolve()
        (workspace / "AGENTS.md").write_text(
            "# Coding Guidelines\nAlways verify bug fixes.\n", encoding="utf-8"
        )
        (workspace / "math.py").write_text(
            "def add(a: int, b: int) -> int:\n    return a - b\n",
            encoding="utf-8",
        )

        sandbox = await Sandbox.create_async(client, SandboxCreateRequest(root_dir=str(workspace)))
        print("1. Workspace AGENTS.md:")
        print((await sandbox.read_file_async(SandboxReadFileRequest(path="AGENTS.md"))).output)
        print("2. Original math.py:")
        print((await sandbox.read_file_async(SandboxReadFileRequest(path="math.py"))).output)

        print("3. Agent fixing math.py with the sandbox tools")
        request = AgentRunRequest(
            agent_name="cli_coding_agent",
            system_prompt="You are a coding agent. Follow the workspace guidelines and verify every fix.",
            user_prompt="Fix the bug in math.py.",
            tools=(await sandbox.agent_tools_async(SandboxToolsRequest())).tools,
        )
        handlers = AgentHandlers(model=scripted(
            ModelResponse(tool_calls=[ToolCall(id="call_1", name="read_file", arguments={"path": "AGENTS.md"})]),
            ModelResponse(tool_calls=[ToolCall(id="call_2", name="edit_file", arguments={"path": "math.py", "target": "return a - b", "replacement": "return a + b"})]),
            ModelResponse(tool_calls=[ToolCall(id="call_3", name="read_file", arguments={"path": "math.py"})]),
            ModelResponse(content="Fixed add() in math.py and verified the change."),
        ))
        result = await client.agent_run_async(request, handlers)
        print(f"   Assistant: {result.content}")
        print(f"   Tool calls: {result.tool_calls_count}")

        print("4. Patched math.py:")
        print((await sandbox.read_file_async(SandboxReadFileRequest(path="math.py"))).output)
        # Release the native directory handle before TemporaryDirectory removes
        # the workspace (important on Windows).
        await sandbox.close_async()
    await client.close_async()


if __name__ == "__main__":
    asyncio.run(main())
