/**
 * Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.
 *
 * Demonstrates:
 * - A bounded Sandbox that prevents path traversal attacks
 * - Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
 * - An agent that drives those tools through a scripted host model
 * - In-process mathematical and data-transformation evaluation (CodeEvaluator)
 * - Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
 */
import { mkdtempSync, realpathSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { CodeEvaluator, IshClient, ModelHandler, PermissionsManager, Sandbox } from "ish-harness";
import { nextReply } from "./helpers.mjs";

function scripted(...responses) {
  const replies = [...responses];
  return ModelHandler.asynchronous(async () => nextReply(replies));
}

async function main(sandboxDir) {
  console.log("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
  const client = await IshClient.openAsync({});

  // 1. Create the sandbox and retrieve its tools
  const sandbox = await Sandbox.createAsync(client, { root_dir: sandboxDir });
  const fsTools = (await sandbox.agentToolsAsync({})).tools ?? [];
  console.log(`1. Loaded ${fsTools.length} filesystem tools: ${fsTools.map((item) => item.name).join(", ")}`);

  // 2. Write and Read a file
  console.log("2. Writing 'config.json' inside sandbox:");
  const written = await sandbox.writeFileAsync({
    path: "config.json",
    content: '{"app": "ish-harness", "port": 8080, "debug": true}',
  });
  console.log(`   ${written.output}`);

  console.log("3. Reading 'config.json':");
  console.log(`   ${(await sandbox.readFileAsync({ path: "config.json" })).output}`);

  // 4. Edit file using exact replacement
  console.log("4. Editing 'config.json' (changing port to 9090):");
  const edited = await sandbox.editFileAsync({ path: "config.json", target: '"port": 8080', replacement: '"port": 9090' });
  console.log(`   ${edited.output}`);

  // 5. List directory contents
  console.log("5. Listing directory:");
  console.log(`   ${(await sandbox.listAsync({ path: "." })).output}`);

  // 6. Pattern search with glob and grep
  console.log("6. Searching for files with glob and grep:");
  console.log(`   glob(*.json) -> ${(await sandbox.globAsync({ pattern: "*.json" })).output}`);
  console.log(`   grep(9090) -> ${(await sandbox.grepAsync({ query: "9090" })).output}`);

  // 7. Path traversal is refused by the sandbox
  console.log("7. Path traversal attempt on '../../etc/passwd':");
  try {
    await sandbox.readFileAsync({ path: "../../etc/passwd" });
    console.log("   NOT BLOCKED");
  } catch {
    console.log("   Blocked: the sandbox refused a path outside its root.");
  }

  // 8. An agent drives the same tools through a scripted host model
  console.log("8. Agent using the filesystem tools:");
  const request = {
    agent_name: "file_assistant",
    system_prompt: "You manage files inside the sandbox.",
    user_prompt: "Save a note and read it back.",
    tools: fsTools,
  };
  const handlers = {
    model: scripted(
      { tool_calls: [{ id: "call_1", name: "write_file", arguments: { path: "notes.txt", content: "Written by the agent." } }] },
      { tool_calls: [{ id: "call_2", name: "read_file", arguments: { path: "notes.txt" } }] },
      { content: "I saved and re-read notes.txt." },
    ),
  };
  const result = await client.agentRunAsync(request, handlers);
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  console.log(`   notes.txt -> ${(await sandbox.readFileAsync({ path: "notes.txt" })).output}`);

  // 9. In-process evaluation
  console.log("9. In-process code evaluation with CodeEvaluator:");
  const evaluator = new CodeEvaluator(client);
  const evaluated = await evaluator.evalCodeAsync({ code: "sum([x**2 for x in range(1, 11)])" });
  await evaluator.closeAsync();
  console.log(`   eval('sum([x**2 for x in range(1, 11)])') -> ${evaluated.output}`);

  // 10. Declarative Permission Rules
  console.log("10. Testing declarative permission enforcement:");
  const permissions = await PermissionsManager.createAsync(client, {
    rules: [
      { paths: [".env*", "secrets/**"], operations: ["*"], mode: "deny" },
      { paths: ["*.json"], operations: ["read", "write"], mode: "allow" },
    ],
  });
  const allowed = String((await permissions.explainAsync({ operation: "read", path: "config.json" })).allowed).toLowerCase();
  const denied = String((await permissions.explainAsync({ operation: "read", path: ".env.secret" })).allowed).toLowerCase();
  console.log(`   Check read on 'config.json': allowed=${allowed}`);
  console.log(`   Check read on '.env.secret': allowed=${denied}`);
  await permissions.closeAsync();

  // 11. Delete file
  console.log("11. Deleting 'config.json' inside sandbox:");
  console.log(`   ${(await sandbox.deleteAsync({ path: "config.json" })).output}`);
  await sandbox.closeAsync();
  await client.closeAsync();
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
