/**
 * Example 03: Progressive Disclosure Skills (agentskills.io Specification).
 *
 * Demonstrates:
 * - Discovery of skills in the agentskills.io format
 * - Level 1: System prompt catalog with name and description
 * - Level 2: On-demand instruction inspection through Rust SkillCatalog operations
 * - Level 3: Reference files and script resources listed by the Rust catalog
 * - Composing the loaded instructions with a host tool, a host subagent and scoped memory
 *   on an agent that runs offline against a scripted host model
 */
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { Agent, HostModelProvider, HostSubagent, IshClient, MemoryStore, SkillCatalog, tool } from "ish-harness";
import { scriptedResponses } from "./helpers.mjs";

async function main() {
  console.log("=== Example 03: Progressive Skills ===");
  const ish = new IshClient();
  const registry = new SkillCatalog(ish);
  const memory = new MemoryStore(ish);
  try {
    // 1. Discover skills adhering to agentskills.io from disk
    const skillsDir = resolve(dirname(fileURLToPath(import.meta.url)), "../python/skills");
    registry.addSearchPath({ path: skillsDir });
    const loaded = registry.list();
    console.log(`1. Discovered ${loaded.length} skills:`);
    for (const [name, description] of loaded) console.log(`   - ${name}: ${description}`);

    // 2. Level 1 Progressive Disclosure: Render system prompt catalog
    console.log("2. Level 1 catalog prompt:");
    console.log(registry.getCatalogPrompt());

    // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
    const reviewDir = join(skillsDir, "code-review");
    const reviewContent = registry.get({ name: "code-review" });
    console.log("3. Level 2 instructions preview for code-review:");
    console.log(reviewContent.slice(0, 160));

    // 4. Level 3 Progressive Disclosure: References & Script Resources
    const refs = registry.listFiles({ skillDir: reviewDir, subdir: "references" });
    console.log(`4. Level 3 references for code-review: ${JSON.stringify(refs)}`);
    const checklist = registry.readReference({ skillDir: reviewDir, skillName: "code-review", relativePath: refs[0] });
    console.log(`   ${refs[0]} preview:`);
    console.log(checklist.slice(0, 180));
    const scripts = registry.listFiles({ skillDir: join(skillsDir, "data-analyst"), subdir: "scripts" });
    console.log(`   Level 3 scripts for data-analyst: ${JSON.stringify(scripts)}`);

    // 5. Compose the loaded skill with the shared Agent inputs
    const runStaticAnalysis = tool(async ({ file_path }) => `Static analysis for ${file_path}: 0 warnings, syntax valid.`, {
      name: "run_static_analysis",
      description: "Run AST analysis on source code.",
      parameters: { type: "object", properties: { file_path: { type: "string" } }, required: ["file_path"] },
    });
    const secAnalyst = new HostSubagent({
      name: "security_analyst",
      description: "Autonomous subagent for deep security analysis.",
      execute: async () => "Security audit pass: No injection or buffer vulnerabilities detected.",
    });

    // MemoryStore remains a direct Rust-backed API. Attach its Rust-generated
    // prompt and tools explicitly through the common Agent fields.
    memory.store({ key: "review_policy", content: "All pull requests must verify security invariants." });
    const activeReview = registry.activate({ name: "code-review" });
    const instructions = [activeReview.content, memory.getSystemPromptBlock()].filter(Boolean).join("\n\n");

    const agent = new Agent(ish, {
      agent_name: "lead_reviewer",
      model_provider: new HostModelProvider(scriptedResponses(
        {
          tool_calls: [
            { id: "call_1", name: "run_static_analysis", arguments: { file_path: "src/main.py" } },
            { id: "call_2", name: "task", arguments: { subagent_name: "security_analyst", prompt: "Audit src/main.py" } },
          ],
        },
        { content: "Review complete: static analysis is clean and the security audit found no issues." },
      )),
      tools: [runStaticAnalysis, ...memory.agentTools()],
      subagents: [secAnalyst],
      instructions,
    });

    console.log("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
    const result = await agent.runAsync("Review src/main.py using the code-review skill.");
    console.log(`   Assistant: ${result.content}`);
    console.log(`   Tool calls: ${result.tool_calls_count}`);
    console.log(`   Memory lookup result: ${memory.get({ key: "review_policy" })}`);
  } finally {
    memory.close();
    registry.close();
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
