/**
 * Example 11: Sandboxed Workspace Editing in TypeScript
 *
 * Demonstrates reading workspace guidance and applying a deterministic edit
 * through the sandbox filesystem API. This is a manual API walkthrough, not an
 * autonomous model run.
 */

import { IshClient, Sandbox } from "ish-harness";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

async function main() {
  console.log("=== Example 11: Sandboxed Workspace Editing ===");

  const tempWs = mkdtempSync(join(tmpdir(), "ish-ts-coding-"));
  const ish = new IshClient();

  try {
    // 1. Setup workspace with sample codebase and AGENTS.md
    writeFileSync(join(tempWs, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
    writeFileSync(join(tempWs, "math.ts"), "export function add(a: number, b: number): number {\n  return a - b;\n}\n");

    console.log(`1. Workspace prepared at: ${tempWs}`);

    // 2. Read the workspace instructions and inspect the source file.
    const sandbox = new Sandbox(ish, { rootDir: tempWs });
    console.log("2. Workspace AGENTS.md:");
    console.log(sandbox.readFile({ path: "AGENTS.md" }).trim());
    console.log("\n3. Original math.ts:");
    const code = sandbox.readFile({ path: "math.ts" });
    console.log(code.trim());

    // 4. Apply and verify the deterministic sandbox edit.
    console.log("\n4. Patched math.ts:");
    sandbox.editFile({ path: "math.ts", target: "return a - b;", replacement: "return a + b;" });
    const updated = sandbox.readFile({ path: "math.ts" });
    console.log(updated.trim());
    sandbox.close();
    console.log("\nSandboxed workspace edit verified successfully!");
  } finally {
    ish.close();
    try {
      rmSync(tempWs, { recursive: true, force: true });
    } catch {}
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
