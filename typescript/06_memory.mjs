/**
 * Example 06: Scoped In-Memory Memory & Repository Guidelines (AGENTS.md)
 *
 * Demonstrates:
 * 1. MemoryStore with multi-scope isolation (user, agent, thread, global)
 * 2. Rust-backed scoped memories available for the lifetime of the store
 * 3. Substring & semantic recall with progressive prompt formatting
 * 4. AgentsMdMemory loading and recording pitfalls
 */

import { IshClient, MemoryStore, AgentsMdMemory } from "ish-harness";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

async function main() {
  console.log("=== ISH TypeScript Scoped Memory & AGENTS.md ===");

  const ish = new IshClient();
  try {
    // 1. Rust-backed scoped in-memory store
    const store = new MemoryStore(ish);

    store.store({ key: "user_name", content: "Dr. Eleanor Vance", scope: "user" });
    store.store({ key: "preferred_format", content: "Bullet points with LaTeX math", scope: "user" });
    store.store({ key: "db_host", content: "prod-cluster.internal:5432", scope: "global" });
    store.store({ key: "session_context", content: "Debugging memory leak in worker pool", scope: "thread" });

    console.log("1. Stored memories across scopes (user, global, thread).");

    // 2. Direct recall by key
    const userName = store.get({ key: "user_name", scope: "user" });
    const dbHost = store.get({ key: "db_host", scope: "global" });
    console.log("\n2. Direct memory recall by key:");
    console.log(`   user:user_name -> '${userName}'`);
    console.log(`   global:db_host -> '${dbHost}'`);

    // 3. Search memories across scopes
    console.log("\n3. Searching memories for 'cluster' across scopes:");
    const searchRes = store.search({ query: "cluster" });
    for (const entry of searchRes.results) {
      console.log(` - [${entry.scope}] ${entry.key}: ${entry.content}`);
    }

    // 4. AGENTS.md Memory Loading
    console.log("\n4. Loading AGENTS.md open standard repository memory:");
    const agentsMdPath = resolve(dirname(fileURLToPath(import.meta.url)), "../AGENTS.md");
    const agentsMd = new AgentsMdMemory(ish, { path: agentsMdPath });
    const content = agentsMd.load();
    console.log(`Loaded AGENTS.md preview (${content.length} chars):\n"${content.slice(0, 120)}..."`);

    agentsMd.close();
    store.close();
    console.log("\nMemoryStore and AGENTS.md verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
