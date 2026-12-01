"""Example 11: Sandboxed Workspace Editing."""

import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import LocalSandbox


async def main() -> None:
    print("=== Example 11: Sandboxed Workspace Editing ===")
    with TemporaryDirectory(prefix="ish_python_workspace_") as temp_dir:
        workspace = Path(temp_dir)
        (workspace / "AGENTS.md").write_text(
            "# Coding Guidelines\nAlways verify bug fixes.\n", encoding="utf-8"
        )
        (workspace / "math.py").write_text(
            "def add(a: int, b: int) -> int:\n    return a - b\n",
            encoding="utf-8",
        )

        sandbox = LocalSandbox(root_dir=workspace)
        print(f"Workspace: {workspace}")
        print("Workspace AGENTS.md:")
        print(await sandbox.read_file("AGENTS.md"))
        print("Original math.py:")
        print(await sandbox.read_file("math.py"))
        await sandbox.edit_file("math.py", "return a - b", "return a + b")
        print("Patched math.py:")
        print(await sandbox.read_file("math.py"))
        # Release the native directory handle before TemporaryDirectory removes
        # the workspace (important on Windows).
        del sandbox


if __name__ == "__main__":
    asyncio.run(main())
