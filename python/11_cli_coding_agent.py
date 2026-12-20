"""Example 11: Sandboxed Workspace Editing.

A coding Agent given a Sandbox (the sandbox member) reads the workspace guidelines, fixes a bug
with the sandbox's edit_file tool and verifies the result, driven by a scripted host model
(the async_model_handler member).
"""

import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Agent, Sandbox


def scripted(*responses):
    replies = iter(responses)

    async def reply(request, chunks):
        return next(replies)

    return reply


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

        sandbox = Sandbox(root_dir=str(workspace))
        print("1. Workspace AGENTS.md:")
        print(sandbox.read_file("AGENTS.md"))
        print("2. Original math.py:")
        print(sandbox.read_file("math.py"))

        print("3. Agent fixing math.py with the sandbox tools")
        agent = Agent(
            name="cli_coding_agent",
            instructions="You are a coding agent. Follow the workspace guidelines and verify every fix.",
            sandbox=sandbox,
            async_model_handler=scripted(
                {"tool_calls": [{"id": "call_1", "name": "read_file", "arguments": {"path": "AGENTS.md"}}]},
                {"tool_calls": [{"id": "call_2", "name": "edit_file", "arguments": {"path": "math.py", "target": "return a - b", "replacement": "return a + b"}}]},
                {"tool_calls": [{"id": "call_3", "name": "read_file", "arguments": {"path": "math.py"}}]},
                {"content": "Fixed add() in math.py and verified the change."},
            ),
        )
        result = await agent.run_async("Fix the bug in math.py.")
        print(f"   Assistant: {result.content}")
        print(f"   Tool calls: {result.tool_calls_count}")

        print("4. Patched math.py:")
        print(sandbox.read_file("math.py"))
        # Release the native directory handle before TemporaryDirectory removes
        # the workspace (important on Windows).
        sandbox.close()


if __name__ == "__main__":
    asyncio.run(main())
