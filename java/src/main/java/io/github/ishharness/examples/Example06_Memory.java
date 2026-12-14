package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.AgentsMdAppendPitfallRequest;
import io.github.ishharness.AgentsMdCreateRequest;
import io.github.ishharness.AgentsMdMemory;
import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryGetRequest;
import io.github.ishharness.MemorySearchRequest;
import io.github.ishharness.MemoryStore;
import io.github.ishharness.MemoryStoreRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

public final class Example06_Memory {
    private static void demoScopedMemory(IshClient ish) throws Exception {
        System.out.println("=== Example 06: Scoped Memory & AGENTS.md ===");
        System.out.println("PART 1: Rust-backed Scoped In-Memory Store");

        // MemoryStore is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        try (MemoryStore store = new MemoryStore(ish)) {
            // 1. Store memories across different scopes
            store.store(MemoryStoreRequest.builder().key("user_name").content("Dr. Eleanor Vance").scope("user").build());
            store.store(MemoryStoreRequest.builder().key("preferred_format").content("Bullet points with LaTeX math").scope("user").build());
            store.store(MemoryStoreRequest.builder().key("db_host").content("prod-cluster.internal:5432").scope("global").build());
            store.store(MemoryStoreRequest.builder().key("session_context").content("Debugging memory leak in worker pool").scope("thread").build());
            System.out.println("1. Stored memories in the Rust-backed scoped store.");

            // 2. Retrieve memories by key
            System.out.println("2. Direct memory recall by key:");
            System.out.println("   user:user_name -> '" + store.get(MemoryGetRequest.builder().key("user_name").scope("user").build()) + "'");
            System.out.println("   user:preferred_format -> '" + store.get(MemoryGetRequest.builder().key("preferred_format").scope("user").build()) + "'");

            // 3. Substring search across all scopes
            System.out.println("3. Substring search across all scopes:");
            for (var entry : store.search(MemorySearchRequest.builder().query("cluster").build()).results()) {
                System.out.println("   Found [" + entry.scope().toUpperCase(Locale.ROOT) + "] " + entry.key() + " = " + entry.content());
            }

            // 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
            System.out.println("4. Attaching Rust-generated memory instructions and tools explicitly:");
            List<IshClient.Tool> tools = IshClient.Tool.fromDescriptors(MAPPER.valueToTree(store.agentTools()));
            System.out.println("   Agent tools: " + tools.stream().map(IshClient.Tool::name).collect(Collectors.joining(", ")));
            List<String> parts = new ArrayList<>();
            for (String part : new String[] {
                "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                store.getSystemPromptBlock()}) if (!part.isEmpty()) parts.add(part);
            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("memory_assistant")
                .instructions(String.join("\n\n", parts)).build())
                .modelProvider(scripted(
                    calls(
                        call("call_1", "recall_memory", Map.of("query", "preferred_format", "scope", "user")),
                        call("call_2", "persist_memory", Map.of("key", "last_question", "content", "Asked for the preferred output format", "scope", "thread"))),
                    reply("Your preferred output format is bullet points with LaTeX math.")))
                .tools(tools));
            String prompt = "What is my preferred output format?";
            System.out.println("   User: " + prompt);
            JsonNode result = agent.runAsync(prompt).get();
            System.out.println("   Assistant: " + result.get("content").asText());
            System.out.println("   Tool calls: " + result.get("tool_calls_count").asLong());
            System.out.println("   Memory persisted by the agent: " + store.get(MemoryGetRequest.builder().key("last_question").scope("thread").build()));
        }
    }

    private static void demoAgentsMd(IshClient ish, Path directory) throws IOException {
        System.out.println("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        Path file = directory.resolve("AGENTS.md");
        // Write initial conventions
        Files.writeString(file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        try (AgentsMdMemory repoMem = new AgentsMdMemory(ish, AgentsMdCreateRequest.builder().path(file.toString()).build())) {
            System.out.println("1. Initial Loaded AGENTS.md:");
            System.out.println(repoMem.load());

            // Record newly learned pitfall
            System.out.println("2. Recording new pitfall observed during execution...");
            repoMem.appendPitfall(AgentsMdAppendPitfallRequest.builder()
                .pitfall("Never mutate shared dictionary in place during concurrent coroutines.")
                .context("Worker pool race condition").build());

            System.out.println("3. Updated AGENTS.md with Pitfalls Section:");
            System.out.println(repoMem.load());
        }
    }

    public static void main(String[] args) throws Exception {
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            demoScopedMemory(ish);
            Path directory = Files.createTempDirectory("ish-memory-demo-");
            try {
                demoAgentsMd(ish, directory);
            } finally {
                try (var walk = Files.walk(directory)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
                }
            }
        }
    }
}
