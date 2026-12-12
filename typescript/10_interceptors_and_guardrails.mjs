/**
 * Example 10: Interceptors, Guardrails, and Metrics in TypeScript
 *
 * Demonstrates:
 * 1. MetricsInterceptor tracking tool calls, agent execution, and latencies
 * 2. Rust-backed GuardrailChecker intercepting denied commands and forbidden keywords
 * 3. OpenTelemetry OTelInterceptor configuration
 */

import { IshClient, MetricsInterceptor, GuardrailChecker, OTelInterceptor } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Guardrails, Metrics & Telemetry ===");

  const ish = new IshClient();
  try {
    // 1. Rust Metrics Tracker
    console.log("1. Recording system metrics via Rust engine:");
    const metrics = new MetricsInterceptor(ish);
    metrics.recordCall({ entityType: "tool", durationMs: 42.5 });
    metrics.recordCall({ entityType: "tool", durationMs: 18.2 });
    metrics.recordCall({ entityType: "agent", durationMs: 120.0 });
    const snap = metrics.snapshot();
    console.log("   Metrics Snapshot:", snap);
    metrics.close();

    // 2. Rust Guardrail Security Checker
    console.log("\n2. Configuring GuardrailChecker with denied commands and blocked keywords:");
    const guard = new GuardrailChecker(ish, {
      deniedCommands: ["rm -rf", "drop database"],
      blockedKeywords: ["TOP_SECRET_API_KEY", "CONFIDENTIAL"],
    });

    // Test safe text
    const safeCheck = guard.check({ payload: "SELECT * FROM users WHERE active = true;" });
    console.log("   Check safe text:", safeCheck ? "VIOLATION" : "SAFE");

    // Test denied command
    const cmdCheck = guard.check({ payload: "rm -rf /var/log/*" });
    console.log("   Check dangerous command ('rm -rf'):", cmdCheck);

    // Test blocked keyword
    const keyCheck = guard.check({ payload: "Here is the TOP_SECRET_API_KEY: 12345" });
    console.log("   Check forbidden keyword:", keyCheck);
    guard.close();

    // 3. OpenTelemetry Interceptor
    console.log("\n3. Testing OpenTelemetry Interceptor:");
    const otel = new OTelInterceptor(ish, {
      serviceName: "ish-service-analytics",
      exportToMemory: true,
    });
    console.log(`   Initialized OTelInterceptor with serviceName: ${otel.describe().service_name}`);
    otel.close();

    console.log("\nInterceptors, Guardrails & Metrics verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
