package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.GuardrailChecker;
import io.github.ishharness.IshClient;
import io.github.ishharness.Metrics;
import java.nio.file.Path;
import java.util.List;

public final class Example10_InterceptorsAndGuardrails {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [10] ISH Java Guardrails, Security & Metrics ===");
            try (GuardrailChecker checker = new GuardrailChecker(ish, List.of("rm -rf", "drop database"), List.of("API_SECRET_KEY"))) {
                var safe = checker.check("SELECT * FROM Orders;");
                System.out.println("Checking safe query: " + (safe == null ? "SAFE" : "VIOLATION"));

                var danger = checker.check("rm -rf /data");
                System.out.println("Checking dangerous command: " + danger.get("message").asText());
            }

            try (Metrics metrics = new Metrics(ish)) {
                metrics.recordCall("tool", 15.5);
                metrics.recordCall("agent", 102.3);
                JsonNode snap = metrics.snapshot();
                System.out.println("Metrics recorded: " + snap.get("total_duration_ms").asDouble() + " ms total.");
            }
        }
    }
}
