"""Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.

Demonstrates:
- A bounded Sandbox that prevents path traversal attacks
- Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute,
  which Rust adds to an Agent given the sandbox member
- An agent that drives those tools through a scripted host model (async_model_handler)
- In-process mathematical and data-transformation evaluation (CodeEvaluator.eval)
- Declarative permission rules (Permissions; allow/deny policies with glob matching)
"""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from ish import Agent, CodeEvaluator, Permissions, Sandbox

# The filesystem tools Rust adds to an agent given a Sandbox (the catalog of the internal sandbox.tools operation).
FS_TOOLS = ("read_file", "write_file", "edit_file", "delete", "ls", "glob", "grep", "execute")


def scripted(*responses):
    replies = iter(responses)

    async def reply(request, chunks):
        return next(replies)

    return reply


async def main(sandbox_dir: Path):
    print("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===")

    # 1. Create the sandbox; an agent given it gets the filesystem tools
    sandbox = Sandbox(root_dir=str(sandbox_dir))
    print(f"1. Loaded {len(FS_TOOLS)} filesystem tools: {', '.join(FS_TOOLS)}")

    # 2. Write and Read a file
    print("2. Writing 'config.json' inside sandbox:")
    written = sandbox.write_file("config.json", '{"app": "ish-harness", "port": 8080, "debug": true}')
    print(f"   {written}")

    print("3. Reading 'config.json':")
    print(f"   {sandbox.read_file('config.json')}")

    # 4. Edit file using exact replacement
    print("4. Editing 'config.json' (changing port to 9090):")
    edited = sandbox.edit_file("config.json", '"port": 8080', replacement='"port": 9090')
    print(f"   {edited}")

    # 5. List directory contents
    print("5. Listing directory:")
    print(f"   {sandbox.list(path='.')}")

    # 6. Pattern search with glob and grep
    print("6. Searching for files with glob and grep:")
    print(f"   glob(*.json) -> {sandbox.glob(pattern='*.json')}")
    print(f"   grep(9090) -> {sandbox.grep('9090')}")

    # 7. Path traversal is refused by the sandbox
    print("7. Path traversal attempt on '../../etc/passwd':")
    try:
        sandbox.read_file("../../etc/passwd")
        print("   NOT BLOCKED")
    except Exception:
        print("   Blocked: the sandbox refused a path outside its root.")

    # 8. An agent drives the same tools through a scripted host model
    print("8. Agent using the filesystem tools:")
    agent = Agent(
        name="file_assistant",
        instructions="You manage files inside the sandbox.",
        sandbox=sandbox,
        async_model_handler=scripted(
            {"tool_calls": [{"id": "call_1", "name": "write_file", "arguments": {"path": "notes.txt", "content": "Written by the agent."}}]},
            {"tool_calls": [{"id": "call_2", "name": "read_file", "arguments": {"path": "notes.txt"}}]},
            {"content": "I saved and re-read notes.txt."},
        ),
    )
    result = await agent.run_async("Save a note and read it back.")
    print(f"   Assistant: {result.content}")
    print(f"   Tool calls: {result.tool_calls_count}")
    print(f"   notes.txt -> {sandbox.read_file('notes.txt')}")

    # 9. In-process evaluation
    print("9. In-process code evaluation with CodeEvaluator:")
    evaluated = CodeEvaluator.eval("sum([x**2 for x in range(1, 11)])")
    print(f"   eval('sum([x**2 for x in range(1, 11)])') -> {evaluated}")

    # 10. Declarative Permission Rules
    print("10. Testing declarative permission enforcement:")
    permissions = Permissions(rules=[
        {"paths": [".env*", "secrets/**"], "operations": ["*"], "mode": "deny"},
        {"paths": ["*.json"], "operations": ["read", "write"], "mode": "allow"},
    ])
    allowed = str(permissions.check("config.json", operation="read").allowed).lower()
    denied = str(permissions.check(".env.secret", operation="read").allowed).lower()
    print(f"   Check read on 'config.json': allowed={allowed}")
    print(f"   Check read on '.env.secret': allowed={denied}")
    permissions.close()

    # 11. Delete file
    print("11. Deleting 'config.json' inside sandbox:")
    print(f"   {sandbox.delete('config.json')}")
    sandbox.close()


if __name__ == "__main__":
    with TemporaryDirectory(prefix="ish-sandbox-demo-") as directory:
        asyncio.run(main(Path(directory).resolve()))
