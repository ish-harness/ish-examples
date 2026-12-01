"""Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.

Demonstrates:
- Bounded LocalSandbox preventing path traversal attacks
- 8 built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
- In-process eval_code tool for mathematical and data-transformation evaluation
- Declarative PermissionRule security engine (allow/deny policies with glob matching)
"""
import asyncio
import os
import shutil
from pathlib import Path
from ish import LocalSandbox, PermissionRule, PermissionsManager, eval_code, filesystem_tools

async def main():
    print("=" * 70)
    print("DEMO: Sandboxed Filesystem & Declarative Permissions")
    print("=" * 70)

    sandbox_dir = Path("./demo_workspace").resolve()
    if sandbox_dir.exists():
        shutil.rmtree(sandbox_dir)
    sandbox_dir.mkdir(parents=True, exist_ok=True)

    # 1. Instantiate the sandbox and retrieve its 8 tools
    sandbox = LocalSandbox(root_dir=sandbox_dir)
    fs_tools = filesystem_tools(root_dir=sandbox_dir)
    tool_map = {t.name: t for t in fs_tools}

    print(f"\n1. Sandbox initialized at: {sandbox_dir}")
    print(f"   Loaded {len(fs_tools)} filesystem tools: {list(tool_map.keys())}")

    # 2. Write and Read a file
    print("\n2. Writing 'config.json' inside sandbox:")
    write_res = await tool_map["write_file"](
        path="config.json",
        content='{"app": "ish-harness", "port": 8080, "debug": true}',
    )
    print(f"   {write_res}")

    print("\n3. Reading 'config.json':")
    read_res = await tool_map["read_file"](path="config.json")
    print(f"   Content:\n{read_res}")

    # 4. Edit file using exact replacement
    print("\n4. Editing 'config.json' (changing port to 9090):")
    edit_res = await tool_map["edit_file"](
        path="config.json",
        target='"port": 8080',
        replacement='"port": 9090',
    )
    print(f"   {edit_res}")

    # 5. List directory contents
    print("\n5. Listing directory:")
    ls_res = await tool_map["ls"](path=".")
    print(f"   Directory listing:\n{ls_res}")

    # 6. Pattern search with glob and grep
    print("\n6. Searching for files with glob and grep:")
    glob_res = await tool_map["glob"](pattern="*.json")
    print(f"   glob(*.json) -> {glob_res}")

    grep_res = await tool_map["grep"](query="9090")
    print(f"   grep('9090') ->\n{grep_res}")

    # 7. In-process Python evaluation
    print("\n7. In-process code evaluation with eval_code:")
    eval_res = await eval_code(
        code="sum([x**2 for x in range(1, 11)])"
    )
    print(f"   eval_code('sum([x**2 for x in range(1, 11)])') -> {eval_res}")

    # 8. Declarative Permission Rules
    print("\n8. Testing declarative permission enforcement:")
    permissions = [
        PermissionRule(paths=[".env*", "secrets/**"], operations=["*"], mode="deny"),
        PermissionRule(paths=["*.json"], operations=["read", "write"], mode="allow"),
    ]
    perm_mgr = PermissionsManager(rules=permissions)

    # Allowed access
    allowed = perm_mgr.check(operation="read", target_path="config.json")
    print(f"   Check read on 'config.json': allowed={allowed}")

    # Denied access
    denied = perm_mgr.check(operation="read", target_path=".env.secret")
    print(f"   Check read on '.env.secret': allowed={denied}")

    # 9. Delete file
    print("\n9. Deleting 'config.json' inside sandbox:")
    del_res = await tool_map["delete"](path="config.json")
    print(f"   {del_res}")

    # Cleanup
    if sandbox_dir.exists():
        shutil.rmtree(sandbox_dir)

if __name__ == "__main__":
    asyncio.run(main())
