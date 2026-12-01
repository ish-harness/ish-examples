package io.github.ishharness.examples;

import io.github.ishharness.ContextStore;
import io.github.ishharness.IshClient;
import java.nio.file.Path;

public final class Example01_Quickstart {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [01] ISH Java Quickstart & Universal Blackboard Context ===");
            try (ContextStore context = new ContextStore(ish)) {
                context.set("mission_objective", "Analyze quarterly energy consumption patterns");
                context.set("status_flag", "READY_FOR_EVALUATION");

                String list = context.listFormatted();
                System.out.println("\nActive Blackboard Entries:\n" + list);

                var tools = context.agentTools("analyst");
                System.out.println("Exported " + tools.size() + " native progressive context tools for LLM reasoning.");
            }
        }
    }
}
