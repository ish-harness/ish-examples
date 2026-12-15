package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.AgentsMdAppendPitfallRequest;
import io.github.ishharness.AgentsMdCreateRequest;
import io.github.ishharness.AgentsMdLoadRequest;
import io.github.ishharness.AgentsMdMemory;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryAgentToolsRequest;
import io.github.ishharness.MemoryCreateRequest;
import io.github.ishharness.MemoryGetRequest;
import io.github.ishharness.MemoryPromptRequest;
import io.github.ishharness.MemorySearchRequest;
import io.github.ishharness.MemoryStore;
import io.github.ishharness.MemoryStoreRequest;
import io.github.ishharness.ToolDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Example 06: Scoped In-Memory Memory &amp; Repository Guidelines (AGENTS.md).
 *
 * <ul>
 *   <li>MemoryStore with multi-scope isolation (user, agent, thread, global)
 *   <li>Rust-backed scoped memories available for the lifetime of the store
 *   <li>Autonomous LLM memory tools: persist_memory and recall_memory, driven by a scripted host model
 *   <li>AGENTS.md parsing and automated pitfall recording (https://agents.md open standard)
 * </ul>
 */
public final class Example06_Memory {
    private static void demoScopedMemory(IshClient client) {
        System.out.println("=== Example 06: Scoped Memory & AGENTS.md ===");
        System.out.println("PART 1: Rust-backed Scoped In-Memory Store");

        // MemoryStore is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        try (MemoryStore store = MemoryStore.create(client, new MemoryCreateRequest())) {
            // 1. Store memories across different scopes
            String[][] memories = {
                {"user_name", "Dr. Eleanor Vance", "user"},
                {"preferred_format", "Bullet points with LaTeX math", "user"},
                {"db_host", "prod-cluster.internal:5432", "global"},
                {"session_context", "Debugging memory leak in worker pool", "thread"},
            };
            for (String[] memory : memories) {
                store.store(new MemoryStoreRequest().withKey(memory[0]).withContent(memory[1]).withScope(memory[2]));
            }
            System.out.println("1. Stored memories in the Rust-backed scoped store.");

            // 2. Retrieve memories by key
            System.out.println("2. Direct memory recall by key:");
            for (String key : List.of("user_name", "preferred_format")) {
                String value = store.get(new MemoryGetRequest().withKey(key).withScope("user")).value().orElse("");
                System.out.println("   user:" + key + " -> '" + value + "'");
            }

            // 3. Substring search across all scopes
            System.out.println("3. Substring search across all scopes:");
            for (var r : store.search(new MemorySearchRequest().withQuery("cluster")).results()) {
                System.out.println("   Found [" + r.scope().toUpperCase(Locale.ROOT) + "] " + r.key() + " = " + r.content());
            }

            // 4. Integrate memory through the request fields; a scripted model uses the memory tools
            System.out.println("4. Attaching Rust-generated memory instructions and tools explicitly:");
            List<ToolDescriptor> tools = store.agentTools(new MemoryAgentToolsRequest()).tools().stream()
                .map(Helpers::descriptor).toList();
            System.out.println("   Agent tools: " + tools.stream().map(item -> item.name().orElse("")).collect(Collectors.joining(", ")));
            String promptBlock = store.getSystemPromptBlock(new MemoryPromptRequest()).promptBlock();
            String prompt = "What is my preferred output format?";
            AgentRunRequest request = new AgentRunRequest()
                .withAgentName("memory_assistant")
                .withSystemPrompt(joinParts(
                    "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                    promptBlock))
                .withUserPrompt(prompt)
                .withTools(tools);
            AgentHandlers handlers = new AgentHandlers().withModel(scripted(
                calls(
                    call("recall_memory", Map.of("query", "preferred_format", "scope", "user")),
                    call("persist_memory", Map.of("key", "last_question", "content", "Asked for the preferred output format", "scope", "thread"))),
                reply("Your preferred output format is bullet points with LaTeX math.")));
            System.out.println("   User: " + prompt);
            var result = client.agentRun(request, handlers, null);
            System.out.println("   Assistant: " + result.content());
            System.out.println("   Tool calls: " + result.toolCallsCount());
            String persisted = store.get(new MemoryGetRequest().withKey("last_question").withScope("thread")).value().orElse("");
            System.out.println("   Memory persisted by the agent: " + persisted);
        }
    }

    private static void demoAgentsMd(IshClient client, Path directory) throws Exception {
        System.out.println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        Path demoAgentsFile = directory.resolve("AGENTS.md");

        // Write initial conventions
        Files.writeString(demoAgentsFile,
            "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        try (AgentsMdMemory repoMem = AgentsMdMemory.create(client, new AgentsMdCreateRequest().withPath(demoAgentsFile.toString()))) {
            System.out.println("1. Initial Loaded AGENTS.md:");
            System.out.println(repoMem.load(new AgentsMdLoadRequest()).content());

            // Record newly learned pitfall
            System.out.println("2. Recording new pitfall observed during execution...");
            repoMem.appendPitfall(new AgentsMdAppendPitfallRequest()
                .withPitfall("Never mutate shared dictionary in place during concurrent coroutines.")
                .withContext("Worker pool race condition"));

            System.out.println("3. Updated AGENTS.md with Pitfalls Section:");
            System.out.println(repoMem.load(new AgentsMdLoadRequest()).content());
        }
    }

    public static void main(String[] args) throws Exception {
        try (IshClient client = IshClient.open(new ClientOptions())) {
            demoScopedMemory(client);
            Path directory = Files.createTempDirectory("ish-memory-demo-");
            try {
                demoAgentsMd(client, directory);
            } finally {
                deleteTree(directory);
            }
        }
    }
}
