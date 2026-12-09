package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.SubagentTaskPrepareRequest;
import java.nio.file.Path;
import java.util.Map;

public final class Example05_Subagents {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [05] ISH Java Subagents & Context Scoping ===");
            var sourceData = Map.of("macro", "positive");
            var prep = ish.ops().subagentTaskPrepare(SubagentTaskPrepareRequest.builder()
                    .prompt("Analyze Q3 hardware margins").sourceDataMap(sourceData)
                    .passByReference(true).subagentInstructions("").build());
            System.out.println("Subagent Prepared Task:\n\"" + prep.prompt().substring(0, Math.min(90, prep.prompt().length())) + "...\"");
        }
    }
}
