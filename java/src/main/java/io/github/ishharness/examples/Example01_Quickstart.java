package io.github.ishharness.examples;

import io.github.ishharness.ContextAgentToolsRequest;
import io.github.ishharness.ContextSetRequest;
import io.github.ishharness.ContextStore;
import io.github.ishharness.IshClient;
import java.nio.file.Path;

public final class Example01_Quickstart {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString())) {
            System.out.println("=== [01] ISH Java Quickstart & Universal Blackboard Context ===");
            try (ContextStore context = new ContextStore(ish)) {
                context.set(ContextSetRequest.builder().key("mission_objective").value("Analyze quarterly energy consumption patterns").build());
                context.set(ContextSetRequest.builder().key("status_flag").value("READY_FOR_EVALUATION").build());

                String list = context.listFormatted();
                System.out.println("\nActive Blackboard Entries:\n" + list);

                var tools = context.agentTools(ContextAgentToolsRequest.builder().agentName("analyst").build());
                System.out.println("Exported " + tools.size() + " native progressive context tools for LLM reasoning.");
            }
        }
    }
}
