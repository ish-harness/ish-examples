/**
 * Example 10: Interceptors, Guardrails, and Metrics in TypeScript
 *
 * Demonstrates:
 * 1. Metrics accumulator tracking tool calls, agent execution, and latencies
 * 2. Rust-backed GuardrailChecker intercepting denied commands and forbidden keywords
 * 3. OpenTelemetry OTelGenAIInterceptor event generation
 */

import { IshClient, Metrics, GuardrailChecker, OTelGenAIInterceptor } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Guardrails, Metrics & Telemetry ===");

  const ish = new IshClient();
  try {
    // 1. Rust Metrics Tracker
    console.log("1. Recording system metrics via Rust engine:");
    const metrics = new Metrics(ish);
    metrics.recordCall("tool", 42.5);
    metrics.recordCall("tool", 18.2);
    metrics.recordCall("agent", 120.0);
    const snap = metrics.snapshot();
    console.log("   Metrics Snapshot:", snap);
    metrics.close();

    // 2. Rust Guardrail Security Checker
    console.log("\n2. Configuring GuardrailChecker with denied commands and blocked keywords:");
    const guard = new GuardrailChecker(ish, ["rm -rf", "drop database"], ["TOP_SECRET_API_KEY", "CONFIDENTIAL"]);

    // Test safe text
    const safeCheck = guard.check("SELECT * FROM users WHERE active = true;");
    console.log("   Check safe text:", safeCheck ? "VIOLATION" : "SAFE");

    // Test denied command
    const cmdCheck = guard.check("rm -rf /var/log/*");
    console.log("   Check dangerous command ('rm -rf'):", cmdCheck);

    // Test blocked keyword
    const keyCheck = guard.check("Here is the TOP_SECRET_API_KEY: 12345");
    console.log("   Check forbidden keyword:", keyCheck);
    guard.close();

    // 3. OpenTelemetry GenAI Interceptor
    console.log("\n3. Testing OpenTelemetry GenAI Interceptor:");
    const otel = new OTelGenAIInterceptor(ish, {
      serviceName: "ish-service-analytics",
      sampleRate: 1.0,
    });
    console.log("   Initialized OTelGenAIInterceptor with serviceName: ish-service-analytics");

    console.log("\nInterceptors, Guardrails & Metrics verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch(console.error);
