/**
 * Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md).
 *
 * Demonstrates:
 * - MemoryStore with multi-scope isolation (user, agent, thread, global)
 * - Rust-backed scoped memories available for the lifetime of the store
 * - Autonomous LLM memory tools: persist_memory and recall_memory, driven by a scripted host model
 * - AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
 */
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent, AgentsMdMemory, HostModelProvider, IshClient, MemoryStore } from "ish-harness";
import { scriptedResponses } from "./helpers.mjs";

async function demoScopedMemory(ish) {
  console.log("=== Example 06: Scoped Memory & AGENTS.md ===");
  console.log("PART 1: Rust-backed Scoped In-Memory Store");

  // MemoryStore is process-local. Use a separate durable workflow or
  // application storage layer when memories must survive process restarts.
  const store = new MemoryStore(ish);

  // 1. Store memories across different scopes
  store.store({ key: "user_name", content: "Dr. Eleanor Vance", scope: "user" });
  store.store({ key: "preferred_format", content: "Bullet points with LaTeX math", scope: "user" });
  store.store({ key: "db_host", content: "prod-cluster.internal:5432", scope: "global" });
  store.store({ key: "session_context", content: "Debugging memory leak in worker pool", scope: "thread" });
  console.log("1. Stored memories in the Rust-backed scoped store.");

  // 2. Retrieve memories by key
  console.log("2. Direct memory recall by key:");
  console.log(`   user:user_name -> '${store.get({ key: "user_name", scope: "user" })}'`);
  console.log(`   user:preferred_format -> '${store.get({ key: "preferred_format", scope: "user" })}'`);

  // 3. Substring search across all scopes
  console.log("3. Substring search across all scopes:");
  for (const entry of store.search({ query: "cluster" }).results) {
    console.log(`   Found [${entry.scope.toUpperCase()}] ${entry.key} = ${entry.content}`);
  }

  // 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
  console.log("4. Attaching Rust-generated memory instructions and tools explicitly:");
  const tools = store.agentTools();
  console.log(`   Agent tools: ${tools.map((item) => item.name).join(", ")}`);
  const agent = new Agent(ish, {
    agent_name: "memory_assistant",
    model_provider: new HostModelProvider(scriptedResponses(
      {
        tool_calls: [
          { id: "call_1", name: "recall_memory", arguments: { query: "preferred_format", scope: "user" } },
          { id: "call_2", name: "persist_memory", arguments: { key: "last_question", content: "Asked for the preferred output format", scope: "thread" } },
        ],
      },
      { content: "Your preferred output format is bullet points with LaTeX math." },
    )),
    instructions: [
      "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
      store.getSystemPromptBlock(),
    ].filter(Boolean).join("\n\n"),
    tools,
  });
  const prompt = "What is my preferred output format?";
  console.log(`   User: ${prompt}`);
  const result = await agent.runAsync(prompt);
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  console.log(`   Memory persisted by the agent: ${store.get({ key: "last_question", scope: "thread" })}`);
  store.close();
}

function demoAgentsMd(ish, directory) {
  console.log("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

  const file = join(directory, "AGENTS.md");
  // Write initial conventions
  writeFileSync(file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

  const repoMem = new AgentsMdMemory(ish, { path: file });
  console.log("1. Initial Loaded AGENTS.md:");
  console.log(repoMem.load());

  // Record newly learned pitfall
  console.log("2. Recording new pitfall observed during execution...");
  repoMem.appendPitfall({
    pitfall: "Never mutate shared dictionary in place during concurrent coroutines.",
    context: "Worker pool race condition",
  });

  console.log("3. Updated AGENTS.md with Pitfalls Section:");
  console.log(repoMem.load());
  repoMem.close();
}

async function main() {
  const ish = new IshClient();
  const directory = mkdtempSync(join(tmpdir(), "ish-memory-demo-"));
  try {
    await demoScopedMemory(ish);
    demoAgentsMd(ish, directory);
  } finally {
    rmSync(directory, { recursive: true, force: true });
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
