/**
 * Example 11: Sandboxed Workspace Editing.
 *
 * A coding agent takes a Sandbox, reads the workspace guidelines, fixes a bug with the sandbox's
 * edit_file tool and verifies the result, driven by a scripted host model.
 */
import { mkdtempSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, Sandbox } from "ish-harness";
import { nextReply } from "./helpers.mjs";

function scripted(...responses) {
  const replies = [...responses];
  return async () => nextReply(replies);
}

async function main(workspace) {
  console.log("=== Example 11: Sandboxed Workspace Editing ===");
  writeFileSync(join(workspace, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n", "utf8");
  writeFileSync(join(workspace, "math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n", "utf8");

  const sandbox = new Sandbox({ root_dir: workspace });
  console.log("1. Workspace AGENTS.md:");
  console.log(await sandbox.readFileAsync("AGENTS.md"));
  console.log("2. Original math.py:");
  console.log(await sandbox.readFileAsync("math.py"));

  console.log("3. Agent fixing math.py with the sandbox tools");
  const agent = new Agent({
    name: "cli_coding_agent",
    instructions: "You are a coding agent. Follow the workspace guidelines and verify every fix.",
    sandbox,
    async_model_handler: scripted(
      { tool_calls: [{ id: "call_1", name: "read_file", arguments: { path: "AGENTS.md" } }] },
      { tool_calls: [{ id: "call_2", name: "edit_file", arguments: { path: "math.py", target: "return a - b", replacement: "return a + b" } }] },
      { tool_calls: [{ id: "call_3", name: "read_file", arguments: { path: "math.py" } }] },
      { content: "Fixed add() in math.py and verified the change." },
    ),
  });
  const result = await agent.runAsync("Fix the bug in math.py.");
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);

  console.log("4. Patched math.py:");
  console.log(await sandbox.readFileAsync("math.py"));
  // Release the native directory handle before the workspace is removed.
  await sandbox.closeAsync();
}

const workspace = realpathSync(mkdtempSync(join(tmpdir(), "ish_node_workspace_")));
main(workspace)
  .catch((error) => {
    console.error(error);
    process.exitCode = 1;
  })
  .finally(() => rmSync(workspace, { recursive: true, force: true }));
