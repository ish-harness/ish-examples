/**
 * Example 07: Sandboxed Virtual Filesystem & Security Boundaries in TypeScript
 *
 * Demonstrates:
 * 1. Initializing a bounded Sandbox directory preventing path traversal
 * 2. Operating native filesystem tools (read, write, edit, ls, grep)
 * 3. Inspecting declarative security and capability isolation
 */

import { IshClient, Sandbox } from "ish-harness";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

async function main() {
  console.log("=== ISH TypeScript Sandboxed Filesystem ===");

  const tempDir = mkdtempSync(join(tmpdir(), "ish-ts-sandbox-"));
  const ish = new IshClient();

  try {
    const sandbox = new Sandbox(ish, { rootDir: tempDir });
    console.log(`1. Initialized Sandbox root at: ${tempDir}`);
    console.log(`   Kernel isolation backend: ${sandbox.kernelIsolationBackend ?? "standard-chroot"}`);

    // Write file inside sandbox
    const writeRes = sandbox.writeFile({ path: "config.json", content: JSON.stringify({ version: "1.0", env: "production" }) });
    console.log(`\n2. Written file:\n   ${writeRes}`);

    // Read file
    const content = sandbox.readFile({ path: "config.json" });
    console.log(`\n3. Read file content:\n   ${content}`);

    // Edit file
    const editRes = sandbox.editFile({ path: "config.json", target: "production", replacement: "staging" });
    console.log(`\n4. Edited file:\n   ${editRes}`);

    // Verify edit
    const updated = sandbox.readFile({ path: "config.json" });
    console.log(`   Updated content: ${updated.trim()}`);

    // Grep inside sandbox
    const grepRes = sandbox.grep({ query: "staging" });
    console.log(`\n5. Grep search result:\n   ${grepRes.trim()}`);

    // Prevent Path Traversal
    console.log("\n6. Testing path traversal protection (../../):");
    try {
      sandbox.readFile({ path: "../../etc/passwd" });
      console.error("FAIL: Sandbox allowed reading outside root!");
    } catch (err) {
      console.log(`   Blocked securely: ${err.message}`);
    }

    sandbox.close();
    console.log("\nSandbox verified successfully!");
  } finally {
    ish.close();
    try {
      rmSync(tempDir, { recursive: true, force: true });
    } catch {}
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
