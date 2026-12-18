/**
 * Example 10: Rust guardrails, metrics, and lifecycle callbacks.
 *
 * Guardrail policy and metric aggregation run in Rust. The lifecycle handler is a host
 * callback invoked by the Rust runner for application-specific logging, and
 * lifecycle_observers attaches the Rust-backed MetricsInterceptor so Rust
 * records the metrics itself.
 */
import assert from "node:assert";
import { GuardrailViolationError, IshClient, LifecycleHandler, MetricsInterceptor, ModelHandler, ToolHandler } from "ish-harness";
import { canonical, nextReply } from "./helpers.mjs";

const searchKnowledge = async (name, /** @type {any} */ { topic }) => `Knowledge on ${topic}: quantum computing uses qubits.`;

const readVault = async (name, /** @type {any} */ { entry }) => `Vault entry ${entry}: restricted launch codes.`;

const SEARCH_KNOWLEDGE = {
  descriptor: {
    name: "search_knowledge",
    description: "Find a short factual answer.",
    parameters: { type: "object", properties: { topic: { type: "string" } }, required: ["topic"] },
  },
  handler: ToolHandler.asynchronous(searchKnowledge),
};
const READ_VAULT = {
  descriptor: {
    name: "read_vault",
    description: "Read an entry from the vault.",
    parameters: { type: "object", properties: { entry: { type: "string" } }, required: ["entry"] },
  },
  handler: ToolHandler.asynchronous(readVault),
};

function scripted(...responses) {
  const replies = [...responses];
  return ModelHandler.asynchronous(async () => nextReply(replies));
}

async function main() {
  console.log("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
  const client = await IshClient.openAsync({});
  const metrics = await MetricsInterceptor.createAsync(client, {});
  const events = [];

  const observe = async (request) => {
    events.push(request.event);
  };

  const observer = (await metrics.observerAsync({})).observer;
  assert(observer !== undefined);
  const request = {
    agent_name: "secure_assistant",
    system_prompt: "Answer briefly using the supplied knowledge tool.",
    user_prompt: "Explain quantum computing.",
    lifecycle_observers: [observer],
    guardrails: {
      tool_input: [{ blocked_keywords: ["secret_key", "social security"] }],
      tool_output: [{ blocked_keywords: ["restricted"] }],
    },
  };
  const handlers = {
    tools: [SEARCH_KNOWLEDGE],
    lifecycle: LifecycleHandler.asynchronous(observe),
    model: scripted(
      { tool_calls: [{ id: "call_1", name: "search_knowledge", arguments: { topic: "quantum computing" } }] },
      { content: "Quantum computing uses qubits." },
    ),
  };
  const result = await client.agentRunAsync(request, handlers);
  console.log("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
  console.log(`   Assistant: ${result.content}`);
  console.log(`   Lifecycle events: ${events.join(", ")}`);
  const snapshot = await metrics.snapshotAsync({});
  console.log(`   Rust metrics: ${canonical({ calls: snapshot.calls, errors: snapshot.errors })}`);

  const blockedInput = {
    agent_name: "guardrail_input_check",
    user_prompt: "Search for the supplied topic.",
    guardrails: { tool_input: [{ blocked_keywords: ["secret_key"] }] },
  };
  try {
    await client.agentRunAsync(blockedInput, {
      tools: [SEARCH_KNOWLEDGE],
      model: scripted({ tool_calls: [{ id: "call_2", name: "search_knowledge", arguments: { topic: "secret_key" } }] }),
    });
    console.log("2. NOT BLOCKED");
  } catch (error) {
    if (!(error instanceof GuardrailViolationError)) throw error;
    console.log(`2. Rust guardrail rejected the tool input: ${error.message}`);
  }

  const blockedOutput = {
    agent_name: "guardrail_output_check",
    user_prompt: "Read the vault entry.",
    guardrails: { tool_output: [{ blocked_keywords: ["restricted"] }] },
  };
  try {
    await client.agentRunAsync(blockedOutput, {
      tools: [READ_VAULT],
      model: scripted({ tool_calls: [{ id: "call_3", name: "read_vault", arguments: { entry: "alpha" } }] }),
    });
    console.log("3. NOT BLOCKED");
  } catch (error) {
    if (!(error instanceof GuardrailViolationError)) throw error;
    console.log(`3. Rust guardrail rejected the tool output: ${error.message}`);
  }

  await metrics.closeAsync();
  await client.closeAsync();
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
