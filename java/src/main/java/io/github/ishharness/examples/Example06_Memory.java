package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Example 06: Scoped In-Memory Memory &amp; Repository Guidelines (AGENTS.md).
 *
 * <ul>
 *   <li>Memory with multi-scope isolation (user, agent, thread, global)
 *   <li>Rust-backed scoped memories available for the lifetime of the object
 *   <li>Autonomous LLM memory tools: persist_memory and recall_memory, which Rust adds to an agent that
 *       has the memory as a member, driven by a scripted host model
 *   <li>AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
 * </ul>
 */
public final class Example06_Memory {
    /** The tools Rust adds to an agent that has a Memory member (agent_tools is internal since 0.2.0). */
    private static final List<String> MEMORY_TOOL_NAMES = List.of("recall_memory", "persist_memory");

    private static void demoScopedMemory() {
        System.out.println("=== Example 06: Scoped Memory & AGENTS.md ===");
        System.out.println("PART 1: Rust-backed Scoped In-Memory Store");

        // Memory is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        try (Memory store = new Memory(new MemoryOptions())) {
            // 1. Store memories across different scopes
            String[][] memories = {
                {"user_name", "Dr. Eleanor Vance", "user"},
                {"preferred_format", "Bullet points with LaTeX math", "user"},
                {"db_host", "prod-cluster.internal:5432", "global"},
                {"session_context", "Debugging memory leak in worker pool", "thread"},
            };
            for (String[] memory : memories) {
                store.store(memory[0], memory[1], new MemoryStoreRequest().withScope(memory[2]));
            }
            System.out.println("1. Stored memories in the Rust-backed scoped store.");

            // 2. Retrieve memories by key
            System.out.println("2. Direct memory recall by key:");
            for (String key : List.of("user_name", "preferred_format")) {
                String value = store.get(key, new MemoryGetRequest().withScope("user"));
                System.out.println("   user:" + key + " -> '" + value + "'");
            }

            // 3. Substring search across all scopes
            System.out.println("3. Substring search across all scopes:");
            for (var r : store.search("cluster").getResults()) {
                System.out.println("   Found [" + r.getScope().toUpperCase(Locale.ROOT) + "] " + r.getKey() + " = " + r.getContent());
            }

            // 4. The memory is a member of the agent: Rust adds its instructions and tools
            System.out.println("4. Attaching Rust-generated memory instructions and tools explicitly:");
            System.out.println("   Agent tools: " + String.join(", ", MEMORY_TOOL_NAMES));
            String prompt = "What is my preferred output format?";
            var model = scripted(
                calls(
                    call("call_1", "recall_memory", Map.of("query", "preferred_format", "scope", "user")),
                    call("call_2", "persist_memory", Map.of("key", "last_question", "content", "Asked for the preferred output format", "scope", "thread"))),
                reply("Your preferred output format is bullet points with LaTeX math."));
            var agent = new Agent()
                .withName("memory_assistant")
                .withInstructions("You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.")
                .withMemory(store)
                .withModelHandler(model::answer);
            System.out.println("   User: " + prompt);
            var result = agent.run(prompt);
            System.out.println("   Assistant: " + result.getContent());
            System.out.println("   Tool calls: " + result.getToolCallsCount());
            String persisted = store.get("last_question", new MemoryGetRequest().withScope("thread"));
            System.out.println("   Memory persisted by the agent: " + persisted);
        }
    }

    private static void demoAgentsMd(Path directory) throws Exception {
        System.out.println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        Path demoAgentsFile = directory.resolve("AGENTS.md");

        // Write initial conventions
        Files.writeString(demoAgentsFile,
            "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        try (AgentsMd repoMem = new AgentsMd(new AgentsMdOptions().withPath(demoAgentsFile.toString()))) {
            System.out.println("1. Initial Loaded AGENTS.md:");
            System.out.println(repoMem.load());

            // Record newly learned pitfall
            System.out.println("2. Recording new pitfall observed during execution...");
            repoMem.appendPitfall("Never mutate shared dictionary in place during concurrent coroutines.",
                new AgentsMdAppendPitfallRequest().withContext("Worker pool race condition"));

            System.out.println("3. Updated AGENTS.md with Pitfalls Section:");
            System.out.println(repoMem.load());
        }
    }

    public static void main(String[] args) throws Exception {
        demoScopedMemory();
        Path directory = Files.createTempDirectory("ish-memory-demo-");
        try {
            demoAgentsMd(directory);
        } finally {
            deleteTree(directory);
        }
    }
}
