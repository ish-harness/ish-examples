/**
 * Example 10: Rust guardrails, metrics, and lifecycle callbacks.
 *
 * Guardrail policy and metric aggregation run in Rust. `lifecycle` is a host
 * callback invoked by the Rust runner for application-specific logging, and
 * `lifecycle_observers` attaches the Rust-backed MetricsInterceptor so Rust
 * records the metrics itself.
 */
import { Agent, GuardrailViolationError, HostModelProvider, IshClient, MetricsInterceptor, tool } from "ish-harness";
import { canonical, scriptedResponses } from "./helpers.mjs";

const searchKnowledge = tool(async ({ topic }) => `Knowledge on ${topic}: quantum computing uses qubits.`, {
  name: "search_knowledge",
  description: "Find a short factual answer.",
  parameters: { type: "object", properties: { topic: { type: "string" } }, required: ["topic"] },
});

const readVault = tool(async ({ entry }) => `Vault entry ${entry}: restricted launch codes.`, {
  name: "read_vault",
  description: "Read an entry from the vault.",
  parameters: { type: "object", properties: { entry: { type: "string" } }, required: ["entry"] },
});

// Each SDK words the wrapper differently; the Rust policy message is the shared part.
const violation = (error) => String(error.message).split("Content Policy Violation:")[1].trim();

async function main() {
  console.log("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
  const ish = new IshClient();
  const metrics = new MetricsInterceptor(ish);
  try {
    const events = [];
    const agent = new Agent(ish, {
      agent_name: "secure_assistant",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "search_knowledge", arguments: { topic: "quantum computing" } }] },
        { content: "Quantum computing uses qubits." },
      )),
      instructions: "Answer briefly using the supplied knowledge tool.",
      tools: [searchKnowledge],
      lifecycle: (event) => {
        events.push(event.event ?? "updated");
      },
      lifecycle_observers: [metrics.observer()],
      guardrails: {
        tool_input: [{ blocked_keywords: ["secret_key", "social security"] }],
        tool_output: [{ blocked_keywords: ["restricted"] }],
      },
    });
    const result = await agent.runAsync("Explain quantum computing.");
    console.log("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
    console.log(`   Assistant: ${result.content}`);
    console.log(`   Lifecycle events: ${events.join(", ")}`);
    const snapshot = metrics.metrics();
    console.log(`   Rust metrics: ${canonical({ calls: snapshot.calls, errors: snapshot.errors })}`);

    const blockedInput = new Agent(ish, {
      agent_name: "guardrail_input_check",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "search_knowledge", arguments: { topic: "secret_key" } }] },
      )),
      tools: [searchKnowledge],
      guardrails: { tool_input: [{ blocked_keywords: ["secret_key"] }] },
    });
    try {
      await blockedInput.runAsync("Search for the supplied topic.");
      console.log("2. NOT BLOCKED");
    } catch (error) {
      if (!(error instanceof GuardrailViolationError)) throw error;
      console.log(`2. Rust guardrail rejected the tool input: ${violation(error)}`);
    }

    const blockedOutput = new Agent(ish, {
      agent_name: "guardrail_output_check",
      model_provider: new HostModelProvider(scriptedResponses(
        { tool_calls: [{ id: "call_1", name: "read_vault", arguments: { entry: "alpha" } }] },
      )),
      tools: [readVault],
      guardrails: { tool_output: [{ blocked_keywords: ["restricted"] }] },
    });
    try {
      await blockedOutput.runAsync("Read the vault entry.");
      console.log("3. NOT BLOCKED");
    } catch (error) {
      if (!(error instanceof GuardrailViolationError)) throw error;
      console.log(`3. Rust guardrail rejected the tool output: ${violation(error)}`);
    }
  } finally {
    metrics.close();
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
