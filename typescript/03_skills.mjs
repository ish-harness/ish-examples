/**
 * Example 03: Progressive Disclosure Skills (agentskills.io Specification).
 *
 * Demonstrates:
 * - Discovery of skills in the agentskills.io format
 * - Level 1: System prompt catalog with name and description
 * - Level 2: On-demand instruction inspection through the Rust-backed Skills object
 * - Level 3: Reference files and script resources listed by the Rust catalog
 * - Composing the loaded instructions with a tool, a subagent and scoped Memory
 *   on an agent that runs offline against a scripted host model
 */
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { Agent, AsyncSubagent, AsyncTool, Memory, Skills } from "ish-harness";
import { nextReply } from "./helpers.mjs";

async function main() {
  console.log("=== Example 03: Progressive Skills ===");

  // 1. Discover skills adhering to agentskills.io from disk
  const skillsDir = resolve(dirname(fileURLToPath(import.meta.url)), "../python/skills");
  const registry = new Skills();
  await registry.addSearchPathAsync(skillsDir);

  const loaded = (await registry.listAsync()).skills ?? [];
  console.log(`1. Discovered ${loaded.length} skills:`);
  for (const [name, description] of loaded) console.log(`   - ${name}: ${description}`);

  // 2. Level 1 Progressive Disclosure: Render system prompt catalog
  console.log("2. Level 1 catalog prompt:");
  console.log(await registry.promptTextAsync());

  // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
  const reviewDir = join(skillsDir, "code-review");
  const reviewContent = (await registry.getAsync("code-review")).content ?? "";
  console.log("3. Level 2 instructions preview for code-review:");
  console.log(reviewContent.slice(0, 160));

  // 4. Level 3 Progressive Disclosure: References & Script Resources
  const refs = await registry.filesAsync(reviewDir, { subdir: "references" });
  console.log(`4. Level 3 references for code-review: ${JSON.stringify(refs)}`);
  const checklist = (await registry.readReferenceAsync(reviewDir, "code-review", refs[0])) ?? "";
  console.log(`   ${refs[0]} preview:`);
  console.log(checklist.slice(0, 180));
  const scripts = await registry.filesAsync(join(skillsDir, "data-analyst"), { subdir: "scripts" });
  console.log(`   Level 3 scripts for data-analyst: ${JSON.stringify(scripts)}`);

  // 5. Compose the loaded skill with a tool, a subagent and scoped memory
  const runStaticAnalysis = async (/** @type {any} */ { file_path }) => `Static analysis for ${file_path}: 0 warnings, syntax valid.`;
  const securityAudit = async () => "Security audit pass: No injection or buffer vulnerabilities detected.";

  const staticAnalysis = new AsyncTool(
    "run_static_analysis",
    "Run AST analysis on source code.",
    "file_path: string",
    runStaticAnalysis,
  );
  const secAnalyst = new AsyncSubagent("security_analyst", "Autonomous subagent for deep security analysis.", securityAudit);

  // Memory is a Rust-backed object: the agent takes it, and Rust adds its prompt block and tools to the run.
  const memory = new Memory();
  await memory.storeAsync("review_policy", "All pull requests must verify security invariants.");
  const activeReview = await registry.activateAsync("code-review");

  const replies = [
    {
      tool_calls: [
        { id: "call_1", name: "run_static_analysis", arguments: { file_path: "src/main.py" } },
        { id: "call_2", name: "task", arguments: { subagent_name: "security_analyst", prompt: "Audit src/main.py" } },
      ],
    },
    { content: "Review complete: static analysis is clean and the security audit found no issues." },
  ];

  const agent = new Agent({
    name: "lead_reviewer",
    instructions: activeReview.content,
    tools: [staticAnalysis],
    subagents: [secAnalyst],
    memory,
    async_model_handler: async () => nextReply(replies),
  });

  console.log("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
  const result = await agent.runAsync("Review src/main.py using the code-review skill.");
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  const recalled = await memory.getAsync("review_policy");
  console.log(`   Memory lookup result: ${recalled}`);

  await memory.closeAsync();
  await registry.closeAsync();
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
