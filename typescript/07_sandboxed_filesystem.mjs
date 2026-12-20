/**
 * Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.
 *
 * Demonstrates:
 * - A bounded Sandbox that prevents path traversal attacks
 * - Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
 * - An agent that takes the Sandbox and drives those tools through a scripted host model
 * - In-process mathematical and data-transformation evaluation (CodeEvaluator.eval)
 * - Declarative permission rules (Permissions; allow/deny policies with glob matching)
 */
import { mkdtempSync, realpathSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, CodeEvaluator, Permissions, Sandbox } from "ish-harness";
import { nextReply } from "./helpers.mjs";

// The filesystem tools Rust adds when an agent takes a Sandbox.
const FS_TOOLS = ["read_file", "write_file", "edit_file", "delete", "ls", "glob", "grep", "execute"];

function scripted(...responses) {
  const replies = [...responses];
  return async () => nextReply(replies);
}

async function main(sandboxDir) {
  console.log("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");

  // 1. Create the sandbox; an agent given it gets the filesystem tools
  const sandbox = new Sandbox({ root_dir: sandboxDir });
  console.log(`1. Loaded ${FS_TOOLS.length} filesystem tools: ${FS_TOOLS.join(", ")}`);

  // 2. Write and Read a file
  console.log("2. Writing 'config.json' inside sandbox:");
  const written = await sandbox.writeFileAsync("config.json", '{"app": "ish-harness", "port": 8080, "debug": true}');
  console.log(`   ${written}`);

  console.log("3. Reading 'config.json':");
  console.log(`   ${await sandbox.readFileAsync("config.json")}`);

  // 4. Edit file using exact replacement
  console.log("4. Editing 'config.json' (changing port to 9090):");
  const edited = await sandbox.editFileAsync("config.json", '"port": 8080', { replacement: '"port": 9090' });
  console.log(`   ${edited}`);

  // 5. List directory contents
  console.log("5. Listing directory:");
  console.log(`   ${await sandbox.listAsync({ path: "." })}`);

  // 6. Pattern search with glob and grep
  console.log("6. Searching for files with glob and grep:");
  console.log(`   glob(*.json) -> ${await sandbox.globAsync({ pattern: "*.json" })}`);
  console.log(`   grep(9090) -> ${await sandbox.grepAsync("9090")}`);

  // 7. Path traversal is refused by the sandbox
  console.log("7. Path traversal attempt on '../../etc/passwd':");
  try {
    await sandbox.readFileAsync("../../etc/passwd");
    console.log("   NOT BLOCKED");
  } catch {
    console.log("   Blocked: the sandbox refused a path outside its root.");
  }

  // 8. An agent takes the same sandbox and drives its tools through a scripted host model
  console.log("8. Agent using the filesystem tools:");
  const agent = new Agent({
    name: "file_assistant",
    instructions: "You manage files inside the sandbox.",
    sandbox,
    async_model_handler: scripted(
      { tool_calls: [{ id: "call_1", name: "write_file", arguments: { path: "notes.txt", content: "Written by the agent." } }] },
      { tool_calls: [{ id: "call_2", name: "read_file", arguments: { path: "notes.txt" } }] },
      { content: "I saved and re-read notes.txt." },
    ),
  });
  const result = await agent.runAsync("Save a note and read it back.");
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  console.log(`   notes.txt -> ${await sandbox.readFileAsync("notes.txt")}`);

  // 9. In-process evaluation
  console.log("9. In-process code evaluation with CodeEvaluator:");
  const evaluated = await CodeEvaluator.evalAsync("sum([x**2 for x in range(1, 11)])");
  console.log(`   eval('sum([x**2 for x in range(1, 11)])') -> ${evaluated}`);

  // 10. Declarative Permission Rules
  console.log("10. Testing declarative permission enforcement:");
  const permissions = new Permissions({
    rules: [
      { paths: [".env*", "secrets/**"], operations: ["*"], mode: "deny" },
      { paths: ["*.json"], operations: ["read", "write"], mode: "allow" },
    ],
  });
  const allowed = String((await permissions.checkAsync("config.json", { operation: "read" })).allowed).toLowerCase();
  const denied = String((await permissions.checkAsync(".env.secret", { operation: "read" })).allowed).toLowerCase();
  console.log(`   Check read on 'config.json': allowed=${allowed}`);
  console.log(`   Check read on '.env.secret': allowed=${denied}`);
  await permissions.closeAsync();

  // 11. Delete file
  console.log("11. Deleting 'config.json' inside sandbox:");
  console.log(`   ${await sandbox.deleteAsync("config.json")}`);
  await sandbox.closeAsync();
}

const directory = realpathSync(mkdtempSync(join(tmpdir(), "ish-sandbox-demo-")));
try {
  await main(directory);
} catch (error) {
  console.error(error);
  process.exitCode = 1;
} finally {
  rmSync(directory, { recursive: true, force: true });
}
