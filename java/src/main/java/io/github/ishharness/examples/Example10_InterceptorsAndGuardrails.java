package io.github.ishharness.examples;

import io.github.ishharness.GuardrailCheckRequest;
import io.github.ishharness.GuardrailCreateRequest;
import io.github.ishharness.GuardrailHandle;
import io.github.ishharness.IshClient;
import io.github.ishharness.MetricsHandle;
import io.github.ishharness.MetricsRecordCallRequest;
import io.github.ishharness.Ops;
import java.nio.file.Path;
import java.util.List;

public final class Example10_InterceptorsAndGuardrails {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [10] ISH Java Guardrails, Security & Metrics ===");
            Ops ops = ish.ops();
            try (GuardrailHandle checker = ops.guardrailCreateHandle(GuardrailCreateRequest.builder()
                    .deniedCommands(List.of("rm -rf", "drop database"))
                    .blockedKeywords(List.of("API_SECRET_KEY")).build())) {
                var safe = checker.check(GuardrailCheckRequest.builder().payload("SELECT * FROM Orders;").build()).violation();
                System.out.println("Checking safe query: " + (safe == null ? "SAFE" : "VIOLATION"));

                var danger = checker.check(GuardrailCheckRequest.builder().payload("rm -rf /data").build()).violation();
                System.out.println("Checking dangerous command: " + danger.message());
            }

            try (MetricsHandle metrics = ops.metricsCreateHandle()) {
                metrics.recordCall(MetricsRecordCallRequest.builder().entityType("tool").durationMs(15.5).build());
                metrics.recordCall(MetricsRecordCallRequest.builder().entityType("agent").durationMs(102.3).build());
                var snap = metrics.snapshot();
                System.out.println("Metrics recorded: " + snap.totalDurationMs() + " ms total.");
            }
        }
    }
}
