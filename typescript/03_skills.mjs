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
import { IshClient, MemoryStore, ModelHandler, SkillCatalog, ToolHandler } from "ish-harness";
import { nextReply } from "./helpers.mjs";

async function main() {
  console.log("=== Example 03: Progressive Skills ===");
  const client = await IshClient.openAsync({});

  // 1. Discover skills adhering to agentskills.io from disk
  const skillsDir = resolve(dirname(fileURLToPath(import.meta.url)), "../python/skills");
  const registry = await SkillCatalog.createAsync(client, {});
  await registry.addSearchPathAsync({ path: skillsDir });

  const loaded = (await registry.listAsync({})).skills ?? [];
  console.log(`1. Discovered ${loaded.length} skills:`);
  for (const [name, description] of loaded) console.log(`   - ${name}: ${description}`);

  // 2. Level 1 Progressive Disclosure: Render system prompt catalog
  console.log("2. Level 1 catalog prompt:");
  console.log((await registry.getCatalogPromptAsync({})).prompt);

  // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
  const reviewDir = join(skillsDir, "code-review");
  const reviewContent = (await registry.getAsync({ name: "code-review" })).content ?? "";
  console.log("3. Level 2 instructions preview for code-review:");
  console.log(reviewContent.slice(0, 160));

  // 4. Level 3 Progressive Disclosure: References & Script Resources
  const refs = (await registry.listFilesAsync({ skill_dir: reviewDir, subdir: "references" })).files ?? [];
  console.log(`4. Level 3 references for code-review: ${JSON.stringify(refs)}`);
  const checklist = (await registry.readReferenceAsync({
    skill_dir: reviewDir,
    skill_name: "code-review",
    relative_path: refs[0],
  })).content ?? "";
  console.log(`   ${refs[0]} preview:`);
  console.log(checklist.slice(0, 180));
  const scripts = (await registry.listFilesAsync({ skill_dir: join(skillsDir, "data-analyst"), subdir: "scripts" })).files;
  console.log(`   Level 3 scripts for data-analyst: ${JSON.stringify(scripts)}`);

  // 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
  const runStaticAnalysis = async (name, /** @type {any} */ { file_path }) => `Static analysis for ${file_path}: 0 warnings, syntax valid.`;
  const securityAudit = async () => "Security audit pass: No injection or buffer vulnerabilities detected.";

  const staticAnalysis = {
    descriptor: {
      name: "run_static_analysis",
      description: "Run AST analysis on source code.",
      parameters: { type: "object", properties: { file_path: { type: "string" } }, required: ["file_path"] },
    },
    handler: ToolHandler.asynchronous(runStaticAnalysis),
  };
  const secAnalyst = {
    descriptor: {
      name: "security_analyst",
      description: "Autonomous subagent for deep security analysis.",
    },
    handler: ToolHandler.asynchronous(securityAudit),
  };

  // MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
  const memory = await MemoryStore.createAsync(client, {});
  await memory.storeAsync({ key: "review_policy", content: "All pull requests must verify security invariants." });
  const activeReview = await registry.activateAsync({ name: "code-review" });
  const memoryPrompt = (await memory.getSystemPromptBlockAsync({})).prompt_block;
  const instructions = [activeReview.content, memoryPrompt].filter(Boolean).join("\n\n");
  const memoryTools = (await memory.agentToolsAsync({})).tools;

  const replies = [
    {
      tool_calls: [
        { id: "call_1", name: "run_static_analysis", arguments: { file_path: "src/main.py" } },
        { id: "call_2", name: "task", arguments: { subagent_name: "security_analyst", prompt: "Audit src/main.py" } },
      ],
    },
    { content: "Review complete: static analysis is clean and the security audit found no issues." },
  ];

  const request = {
    agent_name: "lead_reviewer",
    system_prompt: instructions,
    user_prompt: "Review src/main.py using the code-review skill.",
    tools: memoryTools,
  };
  const handlers = {
    tools: [staticAnalysis],
    hostSubagents: [secAnalyst],
    model: ModelHandler.asynchronous(async () => nextReply(replies)),
  };

  console.log("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
  const result = await client.agentRunAsync(request, handlers);
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  const recalled = (await memory.getAsync({ key: "review_policy" })).value;
  console.log(`   Memory lookup result: ${recalled}`);

  await memory.closeAsync();
  await registry.closeAsync();
  await client.closeAsync();
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
