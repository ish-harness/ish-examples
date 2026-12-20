/**
 * Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).
 *
 * Demonstrates:
 * - Memory with multi-scope isolation (user, agent, thread, global)
 * - Rust-backed scoped memories available for the lifetime of the object
 * - Autonomous LLM memory tools: persist_memory and recall_memory, added by Rust when the agent takes the Memory,
 *   driven by a scripted host model
 * - AGENTS.md parsing and automated pitfall recording with AgentsMd (https://agents.md open standard)
 */
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, AgentsMd, Memory } from "ish-harness";
import { nextReply } from "./helpers.mjs";

// The tools Rust adds when an agent takes a Memory.
const MEMORY_TOOLS = ["recall_memory", "persist_memory"];

function scripted(...responses) {
  const replies = [...responses];
  return async () => nextReply(replies);
}

async function demoScopedMemory() {
  console.log("=== Example 06: Scoped Memory & AGENTS.md ===");
  console.log("PART 1: Rust-backed Scoped In-Memory Store");

  // Memory is process-local. Use a separate durable workflow or
  // application storage layer when memories must survive process restarts.
  const store = new Memory();

  // 1. Store memories across different scopes
  for (const [key, content, scope] of [
    ["user_name", "Dr. Eleanor Vance", "user"],
    ["preferred_format", "Bullet points with LaTeX math", "user"],
    ["db_host", "prod-cluster.internal:5432", "global"],
    ["session_context", "Debugging memory leak in worker pool", "thread"],
  ]) {
    await store.storeAsync(key, content, { scope });
  }
  console.log("1. Stored memories in the Rust-backed scoped store.");

  // 2. Retrieve memories by key
  console.log("2. Direct memory recall by key:");
  for (const key of ["user_name", "preferred_format"]) {
    const value = await store.getAsync(key, { scope: "user" });
    console.log(`   user:${key} -> '${value}'`);
  }

  // 3. Substring search across all scopes
  console.log("3. Substring search across all scopes:");
  for (const r of (await store.searchAsync("cluster")).results ?? []) {
    console.log(`   Found [${(r.scope ?? "").toUpperCase()}] ${r.key} = ${r.content}`);
  }

  // 4. The agent takes the Memory: Rust adds its instructions and tools; a scripted model uses the memory tools
  console.log("4. Attaching Rust-generated memory instructions and tools explicitly:");
  console.log(`   Agent tools: ${MEMORY_TOOLS.join(", ")}`);
  const prompt = "What is my preferred output format?";
  const agent = new Agent({
    name: "memory_assistant",
    instructions: "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
    memory: store,
    async_model_handler: scripted(
      {
        tool_calls: [
          { id: "call_1", name: "recall_memory", arguments: { query: "preferred_format", scope: "user" } },
          {
            id: "call_2",
            name: "persist_memory",
            arguments: { key: "last_question", content: "Asked for the preferred output format", scope: "thread" },
          },
        ],
      },
      { content: "Your preferred output format is bullet points with LaTeX math." },
    ),
  });
  console.log(`   User: ${prompt}`);
  const result = await agent.runAsync(prompt);
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  const persisted = await store.getAsync("last_question", { scope: "thread" });
  console.log(`   Memory persisted by the agent: ${persisted}`);
  await store.closeAsync();
}

async function demoAgentsMd(directory) {
  console.log("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

  const demoAgentsFile = join(directory, "AGENTS.md");

  // Write initial conventions
  writeFileSync(
    demoAgentsFile,
    "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n",
    "utf8",
  );

  const repoMem = new AgentsMd({ path: demoAgentsFile });
  console.log("1. Initial Loaded AGENTS.md:");
  console.log(await repoMem.loadAsync());

  // Record newly learned pitfall
  console.log("2. Recording new pitfall observed during execution...");
  await repoMem.appendPitfallAsync("Never mutate shared dictionary in place during concurrent coroutines.", {
    context: "Worker pool race condition",
  });

  console.log("3. Updated AGENTS.md with Pitfalls Section:");
  console.log(await repoMem.loadAsync());
  await repoMem.closeAsync();
}

async function main() {
  await demoScopedMemory();
  const directory = mkdtempSync(join(tmpdir(), "ish-memory-demo-"));
  try {
    await demoAgentsMd(directory);
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
