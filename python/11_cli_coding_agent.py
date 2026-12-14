"""Example 11: Sandboxed Workspace Editing.

A coding agent reads the workspace guidelines, fixes a bug with the sandbox's
edit_file tool and verifies the result, driven by a scripted host model.
"""

import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Agent, AgentRequest, HostModelProvider, LocalSandbox, ModelResponse, ToolCall, filesystem_tools


def scripted(*responses: ModelResponse) -> HostModelProvider:
    replies = iter(responses)
    return HostModelProvider(lambda _request: next(replies))


async def main() -> None:
    print("=== Example 11: Sandboxed Workspace Editing ===")
    with TemporaryDirectory(prefix="ish_python_workspace_") as temp_dir:
        workspace = Path(temp_dir).resolve()
        (workspace / "AGENTS.md").write_text(
            "# Coding Guidelines\nAlways verify bug fixes.\n", encoding="utf-8"
        )
        (workspace / "math.py").write_text(
            "def add(a: int, b: int) -> int:\n    return a - b\n",
            encoding="utf-8",
        )

        sandbox = LocalSandbox(root_dir=workspace)
        print("1. Workspace AGENTS.md:")
        print(await sandbox.read_file("AGENTS.md"))
        print("2. Original math.py:")
        print(await sandbox.read_file("math.py"))

        print("3. Agent fixing math.py with the sandbox tools")
        agent = Agent(request=AgentRequest(
            agent_name="cli_coding_agent",
            model_provider=scripted(
                ModelResponse(tool_calls=[ToolCall(name="read_file", arguments={"path": "AGENTS.md"})]),
                ModelResponse(tool_calls=[ToolCall(name="edit_file", arguments={"path": "math.py", "target": "return a - b", "replacement": "return a + b"})]),
                ModelResponse(tool_calls=[ToolCall(name="read_file", arguments={"path": "math.py"})]),
                ModelResponse(content="Fixed add() in math.py and verified the change."),
            ),
            instructions="You are a coding agent. Follow the workspace guidelines and verify every fix.",
            tools=filesystem_tools(sandbox).tools,
        ))
        result = await agent.run_async("Fix the bug in math.py.")
        print(f"   Assistant: {result.content}")
        print(f"   Tool calls: {result.tool_calls_count}")

        print("4. Patched math.py:")
        print(await sandbox.read_file("math.py"))
        # Release the native directory handle before TemporaryDirectory removes
        # the workspace (important on Windows).
        sandbox.close()


if __name__ == "__main__":
    asyncio.run(main())
