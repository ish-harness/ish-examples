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
import { AgentsMdMemory, IshClient, MemoryStore, ModelHandler } from "ish-harness";
import { nextReply } from "./helpers.mjs";

function scripted(...responses) {
  const replies = [...responses];
  return ModelHandler.asynchronous(async () => nextReply(replies));
}

async function demoScopedMemory(client) {
  console.log("=== Example 06: Scoped Memory & AGENTS.md ===");
  console.log("PART 1: Rust-backed Scoped In-Memory Store");

  // MemoryStore is process-local. Use a separate durable workflow or
  // application storage layer when memories must survive process restarts.
  const store = await MemoryStore.createAsync(client, {});

  // 1. Store memories across different scopes
  for (const [key, content, scope] of [
    ["user_name", "Dr. Eleanor Vance", "user"],
    ["preferred_format", "Bullet points with LaTeX math", "user"],
    ["db_host", "prod-cluster.internal:5432", "global"],
    ["session_context", "Debugging memory leak in worker pool", "thread"],
  ]) {
    await store.storeAsync({ key, content, scope });
  }
  console.log("1. Stored memories in the Rust-backed scoped store.");

  // 2. Retrieve memories by key
  console.log("2. Direct memory recall by key:");
  for (const key of ["user_name", "preferred_format"]) {
    const value = (await store.getAsync({ key, scope: "user" })).value;
    console.log(`   user:${key} -> '${value}'`);
  }

  // 3. Substring search across all scopes
  console.log("3. Substring search across all scopes:");
  for (const r of (await store.searchAsync({ query: "cluster" })).results ?? []) {
    console.log(`   Found [${(r.scope ?? "").toUpperCase()}] ${r.key} = ${r.content}`);
  }

  // 4. Integrate memory through the request fields; a scripted model uses the memory tools
  console.log("4. Attaching Rust-generated memory instructions and tools explicitly:");
  const tools = (await store.agentToolsAsync({})).tools ?? [];
  console.log(`   Agent tools: ${tools.map((item) => item.name).join(", ")}`);
  const promptBlock = (await store.getSystemPromptBlockAsync({})).prompt_block;
  const prompt = "What is my preferred output format?";
  const request = {
    agent_name: "memory_assistant",
    system_prompt: [
      "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
      promptBlock,
    ].filter(Boolean).join("\n\n"),
    user_prompt: prompt,
    tools,
  };
  const handlers = {
    model: scripted(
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
  };
  console.log(`   User: ${prompt}`);
  const result = await client.agentRunAsync(request, handlers);
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Tool calls: ${result.tool_calls_count}`);
  const persisted = (await store.getAsync({ key: "last_question", scope: "thread" })).value;
  console.log(`   Memory persisted by the agent: ${persisted}`);
  await store.closeAsync();
}

async function demoAgentsMd(client, directory) {
  console.log("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

  const demoAgentsFile = join(directory, "AGENTS.md");

  // Write initial conventions
  writeFileSync(
    demoAgentsFile,
    "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n",
    "utf8",
  );

  const repoMem = await AgentsMdMemory.createAsync(client, { path: demoAgentsFile });
  console.log("1. Initial Loaded AGENTS.md:");
  console.log((await repoMem.loadAsync({})).content);

  // Record newly learned pitfall
  console.log("2. Recording new pitfall observed during execution...");
  await repoMem.appendPitfallAsync({
    pitfall: "Never mutate shared dictionary in place during concurrent coroutines.",
    context: "Worker pool race condition",
  });

  console.log("3. Updated AGENTS.md with Pitfalls Section:");
  console.log((await repoMem.loadAsync({})).content);
  await repoMem.closeAsync();
}

async function main() {
  const client = await IshClient.openAsync({});
  try {
    await demoScopedMemory(client);
    const directory = mkdtempSync(join(tmpdir(), "ish-memory-demo-"));
    try {
      await demoAgentsMd(client, directory);
    } finally {
      rmSync(directory, { recursive: true, force: true });
    }
  } finally {
    await client.closeAsync();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
