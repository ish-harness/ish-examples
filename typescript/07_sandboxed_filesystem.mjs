/**
 * Example 07: Sandboxed Virtual Filesystem & Declarative Permissions.
 *
 * Demonstrates:
 * - Bounded LocalSandbox preventing path traversal attacks
 * - 8 built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
 * - An Agent that drives those tools through a scripted host model
 * - CodeEvaluator for in-process mathematical and data-transformation evaluation (the eval_code tool)
 * - Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
 */
import { mkdtempSync, realpathSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, CodeEvaluator, HostModelProvider, IshClient, LocalSandbox, PermissionsManager, filesystemTools } from "ish-harness";
import { scriptedResponses } from "./helpers.mjs";

async function main(sandboxDir) {
  console.log("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
  const ish = new IshClient();
  const sandbox = new LocalSandbox({ rootDir: sandboxDir });
  try {
    // 1. Instantiate the sandbox and retrieve its 8 tools
    const fsTools = filesystemTools(sandbox).tools;
    console.log(`1. Loaded ${fsTools.length} filesystem tools: ${fsTools.map((item) => item.name).join(", ")}`);

    // 2. Write and Read a file
    console.log("2. Writing 'config.json' inside sandbox:");
    console.log(`   ${sandbox.writeFile({ path: "config.json", content: '{"app": "ish-harness", "port": 8080, "debug": true}' })}`);

    console.log("3. Reading 'config.json':");
    console.log(`   ${sandbox.readFile({ path: "config.json" })}`);

    // 4. Edit file using exact replacement
    console.log("4. Editing 'config.json' (changing port to 9090):");
    console.log(`   ${sandbox.editFile({ path: "config.json", target: '"port": 8080', replacement: '"port": 9090' })}`);

    // 5. List directory contents
    console.log("5. Listing directory:");
    console.log(`   ${sandbox.ls({ path: "." })}`);

    // 6. Pattern search with glob and grep
    console.log("6. Searching for files with glob and grep:");
    console.log(`   glob(*.json) -> ${sandbox.glob({ pattern: "*.json" })}`);
    console.log(`   grep(9090) -> ${sandbox.grep({ query: "9090" })}`);

    // 7. Path traversal is refused by the sandbox
    console.log("7. Path traversal attempt on '../../etc/passwd':");
    try {
      sandbox.readFile({ path: "../../etc/passwd" });
      console.log("   NOT BLOCKED");
    } catch {
      console.log("   Blocked: the sandbox refused a path outside its root.");
    }

    // 8. An agent drives the same tools through a scripted host model
    console.log("8. Agent using the filesystem tools:");
    const agent = new Agent(ish, {
      agent_name: "file_assistant",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "write_file", arguments: { path: "notes.txt", content: "Written by the agent." } }] },
        { tool_calls: [{ id: "call_2", name: "read_file", arguments: { path: "notes.txt" } }] },
        { content: "I saved and re-read notes.txt." },
      )),
      instructions: "You manage files inside the sandbox.",
      tools: [...fsTools],
    });
    const result = await agent.runAsync("Save a note and read it back.");
    console.log(`   Assistant: ${result.content}`);
    console.log(`   Tool calls: ${result.tool_calls_count}`);
    console.log(`   notes.txt -> ${sandbox.readFile({ path: "notes.txt" })}`);

    // 9. In-process Python evaluation
    console.log("9. In-process code evaluation with CodeEvaluator:");
    const expression = "sum([x**2 for x in range(1, 11)])";
    console.log(`   eval_code('${expression}') -> ${new CodeEvaluator(ish).evalCode({ code: expression })}`);

    // 10. Declarative Permission Rules
    console.log("10. Testing declarative permission enforcement:");
    const permissions = new PermissionsManager(ish, {
      rules: [
        { paths: [".env*", "secrets/**"], operations: ["*"], mode: "deny" },
        { paths: ["*.json"], operations: ["read", "write"], mode: "allow" },
      ],
    });
    console.log(`   Check read on 'config.json': allowed=${permissions.check({ operation: "read", path: "config.json" })}`);
    console.log(`   Check read on '.env.secret': allowed=${permissions.check({ operation: "read", path: ".env.secret" })}`);
    permissions.close();

    // 11. Delete file
    console.log("11. Deleting 'config.json' inside sandbox:");
    console.log(`   ${sandbox.delete({ path: "config.json" })}`);
  } finally {
    sandbox.close();
    ish.close();
  }
}

const directory = realpathSync(mkdtempSync(join(tmpdir(), "ish-sandbox-demo-")));
main(directory)
  .catch((error) => {
    console.error(error);
    process.exitCode = 1;
  })
  .finally(() => rmSync(directory, { recursive: true, force: true }));
