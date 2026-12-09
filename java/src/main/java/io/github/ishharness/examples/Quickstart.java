package io.github.ishharness.examples;

import io.github.ishharness.ContextAgentToolsRequest;
import io.github.ishharness.ContextSetRequest;
import io.github.ishharness.ContextStore;
import io.github.ishharness.IshClient;
import java.nio.file.Path;

public final class Quickstart {
    public static void main(String[] args) {
        System.out.println("=== ISH Java SDK Quickstart (JDK 25+ Panama FFM) ===");

        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("Connected to ISH Native Core via Panama FFM API.");

            // 1. Universal Blackboard Working Memory
            System.out.println("\n[1] Initializing Universal Blackboard working state...");
            try (ContextStore context = new ContextStore(ish.ops())) {
                context.set(ContextSetRequest.builder().key("user_role").value("Data Platform Engineer").build());
                context.set(ContextSetRequest.builder().key("active_cluster").value("us-east-1.prod.analytics").build());

                String formatted = context.listFormatted();
                System.out.println("Active Blackboard Entries:\n" + formatted);

                // 2. Export progressive context tools
                var agentTools = context.agentTools(ContextAgentToolsRequest.builder().agentName("engineer").build());
                System.out.println("\n[2] Exported " + agentTools.size() + " native progressive tools for LLM reasoning.");
            }

            // 3. Fast In-Memory Agent Execution Check
            var request = new IshClient.AgentRequest(
                    "gpt-4o-mini",
                    "You are a helpful assistant.",
                    "Hello from Java!")
                    .provider("openai_chat")
                    .maxTurns(3);

            if (System.getenv("OPENAI_API_KEY") != null && !System.getenv("OPENAI_API_KEY").isEmpty()) {
                System.out.println("\n[3] Running agent with live OpenAI provider...");
                var response = ish.runAgent(request);
                System.out.println("\nAgent Response:\n" + response.toPrettyString());
            } else {
                System.out.println("\n[3] Set OPENAI_API_KEY to execute live model runs.");
                System.out.println("Java Panama FFM bridge, blackboard state, and tool descriptors verified successfully!");
            }
        }
    }
}
