/**
 * Example 05: Isolated Subagent Task Preparation in TypeScript
 *
 * Demonstrates Rust-backed task normalization, context scoping, and prompt preparation.
 */

import { IshClient, SubagentSupport } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Subagent Task Preparation ===");

  const ish = new IshClient();
  try {
    // Context selection and prompt formatting are performed by Rust.
    const subSupport = new SubagentSupport(ish);
    const prep = subSupport.prepareTask({
      prompt: "Analyze market trends for semiconductors in Q3",
      sourceData: [{ key: "macro_context", value: "Interest rates stable, supply chains normalized" }],
      passByReference: true,
    });
    console.log("1. Prepared Isolated Subagent Task Prompt:");
    console.log(`   "${prep.prompt}"`);

    console.log("\nRust-backed subagent task preparation verified.");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
