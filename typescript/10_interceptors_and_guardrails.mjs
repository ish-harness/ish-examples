/**
 * Example 10: Rust guardrails, metrics, and lifecycle callbacks.
 *
 * Guardrail policy and metric aggregation run in Rust. The agent's on_lifecycle member is a host
 * callback invoked by the Rust runner for application-specific logging, and its
 * lifecycle_observers member attaches the observer of the Rust-backed Metrics object so Rust
 * records the metrics itself.
 */
import assert from "node:assert";
import { Agent, AsyncTool, Metrics, errors } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

const searchKnowledge = async (/** @type {any} */ { topic }) => `Knowledge on ${topic}: quantum computing uses qubits.`;

const readVault = async (/** @type {any} */ { entry }) => `Vault entry ${entry}: restricted launch codes.`;

const SEARCH_KNOWLEDGE = new AsyncTool("search_knowledge", "Find a short factual answer.", "topic: string", searchKnowledge);
const READ_VAULT = new AsyncTool("read_vault", "Read an entry from the vault.", "entry: string", readVault);

function scripted(...responses) {
  const replies = [...responses];
  return async () => nextReply(replies);
}

async function main() {
  console.log("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
  const metrics = new Metrics();
  const events = [];

  const observe = (/** @type {any} */ request) => {
    events.push(request.event);
  };

  const observer = await metrics.observerAsync();
  assert(observer !== undefined);
  const agent = new Agent({
    name: "secure_assistant",
    instructions: "Answer briefly using the supplied knowledge tool.",
    tools: [SEARCH_KNOWLEDGE],
    lifecycle_observers: [observer],
    guardrails: {
      tool_input: [{ blocked_keywords: ["secret_key", "social security"] }],
      tool_output: [{ blocked_keywords: ["restricted"] }],
    },
    on_lifecycle: observe,
    async_model_handler: scripted(
      { tool_calls: [{ id: "call_1", name: "search_knowledge", arguments: { topic: "quantum computing" } }] },
      { content: "Quantum computing uses qubits." },
    ),
  });
  const result = await agent.runAsync("Explain quantum computing.");
  console.log("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Lifecycle events: ${events.join(", ")}`);
  const snapshot = await metrics.snapshotAsync();
  console.log(`   Rust metrics: ${canonical({ calls: snapshot.calls, errors: snapshot.errors })}`);

  const blockedInput = new Agent({
    name: "guardrail_input_check",
    tools: [SEARCH_KNOWLEDGE],
    guardrails: { tool_input: [{ blocked_keywords: ["secret_key"] }] },
    async_model_handler: scripted({ tool_calls: [{ id: "call_2", name: "search_knowledge", arguments: { topic: "secret_key" } }] }),
  });
  try {
    await blockedInput.runAsync("Search for the supplied topic.");
    console.log("2. NOT BLOCKED");
  } catch (error) {
    if (!(error instanceof errors.GuardrailViolationError)) throw error;
    console.log(`2. Rust guardrail rejected the tool input: ${error.message}`);
  }

  const blockedOutput = new Agent({
    name: "guardrail_output_check",
    tools: [READ_VAULT],
    guardrails: { tool_output: [{ blocked_keywords: ["restricted"] }] },
    async_model_handler: scripted({ tool_calls: [{ id: "call_3", name: "read_vault", arguments: { entry: "alpha" } }] }),
  });
  try {
    await blockedOutput.runAsync("Read the vault entry.");
    console.log("3. NOT BLOCKED");
  } catch (error) {
    if (!(error instanceof errors.GuardrailViolationError)) throw error;
    console.log(`3. Rust guardrail rejected the tool output: ${error.message}`);
  }

  await metrics.closeAsync();
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
