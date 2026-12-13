package io.github.ishharness.examples;

import io.github.ishharness.GuardrailCheckRequest;
import io.github.ishharness.GuardrailCreateRequest;
import io.github.ishharness.GuardrailChecker;
import io.github.ishharness.IshClient;
import io.github.ishharness.MetricsInterceptor;
import io.github.ishharness.MetricsRecordCallRequest;
import java.nio.file.Path;
import java.util.List;

public final class Example10_InterceptorsAndGuardrails {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString())) {
            System.out.println("=== [10] ISH Java Guardrails, Security & Metrics ===");
            IshClient ops = ish;
            try (GuardrailChecker checker = new GuardrailChecker(ops, GuardrailCreateRequest.builder()
                    .deniedCommands(List.of("rm -rf", "drop database"))
                    .blockedKeywords(List.of("API_SECRET_KEY")).build())) {
                var safe = checker.check(GuardrailCheckRequest.builder().payload("SELECT * FROM Orders;").build());
                System.out.println("Checking safe query: " + (safe == null ? "SAFE" : "VIOLATION"));

                var danger = checker.check(GuardrailCheckRequest.builder().payload("rm -rf /data").build());
                System.out.println("Checking dangerous command: " + danger.message());
            }

            try (MetricsInterceptor metrics = new MetricsInterceptor(ops)) {
                metrics.recordCall(MetricsRecordCallRequest.builder().entityType("tool").durationMs(15.5).build());
                metrics.recordCall(MetricsRecordCallRequest.builder().entityType("agent").durationMs(102.3).build());
                var snap = metrics.snapshot();
                System.out.println("Metrics recorded: " + snap.totalDurationMs() + " ms total.");
            }
        }
    }
}
