package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.GuardrailViolationException;
import io.github.ishharness.IshClient;
import io.github.ishharness.MetricsInterceptor;
import io.github.ishharness.MetricsSnapshotResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Example10_InterceptorsAndGuardrails {
    // Each SDK words the wrapper differently; the Rust policy message is the shared part.
    private static String violation(Exception error) {
        return error.getMessage().split("Content Policy Violation:")[1].trim();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString());
             MetricsInterceptor metrics = new MetricsInterceptor(ish)) {
            IshClient.Tool searchKnowledge = tool("search_knowledge", "Find a short factual answer.",
                "{\"type\":\"object\",\"properties\":{\"topic\":{\"type\":\"string\"}},\"required\":[\"topic\"]}",
                arguments -> "Knowledge on " + arguments.get("topic").asText() + ": quantum computing uses qubits.");
            IshClient.Tool readVault = tool("read_vault", "Read an entry from the vault.",
                "{\"type\":\"object\",\"properties\":{\"entry\":{\"type\":\"string\"}},\"required\":[\"entry\"]}",
                arguments -> "Vault entry " + arguments.get("entry").asText() + ": restricted launch codes.");

            List<String> events = new ArrayList<>();
            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("secure_assistant")
                .instructions("Answer briefly using the supplied knowledge tool.").build())
                .modelProvider(scripted(
                    calls(call("call_1", "search_knowledge", Map.of("topic", "quantum computing"))),
                    reply("Quantum computing uses qubits.")))
                .tools(List.of(searchKnowledge))
                .lifecycle(request -> {
                    events.add(request.has("event") ? request.get("event").asText() : "updated");
                    return null;
                })
                .lifecycleObservers(List.of(metrics.observer()))
                .guardrails(MAPPER.valueToTree(Map.of(
                    "tool_input", List.of(Map.of("blocked_keywords", List.of("secret_key", "social security"))),
                    "tool_output", List.of(Map.of("blocked_keywords", List.of("restricted")))))));
            JsonNode result = agent.run("Explain quantum computing.");
            System.out.println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
            System.out.println("   Assistant: " + result.get("content").asText());
            System.out.println("   Lifecycle events: " + String.join(", ", events));
            MetricsSnapshotResponse snapshot = metrics.metrics();
            System.out.println("   Rust metrics: " + canonical(Map.of("calls", snapshot.calls(), "errors", snapshot.errors())));

            Agent blockedInput = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("guardrail_input_check").build())
                .modelProvider(scripted(calls(call("call_1", "search_knowledge", Map.of("topic", "secret_key")))))
                .tools(List.of(searchKnowledge))
                .guardrails(MAPPER.valueToTree(Map.of("tool_input", List.of(Map.of("blocked_keywords", List.of("secret_key")))))));
            try {
                blockedInput.run("Search for the supplied topic.");
                System.out.println("2. NOT BLOCKED");
            } catch (GuardrailViolationException error) {
                System.out.println("2. Rust guardrail rejected the tool input: " + violation(error));
            }

            Agent blockedOutput = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("guardrail_output_check").build())
                .modelProvider(scripted(calls(call("call_1", "read_vault", Map.of("entry", "alpha")))))
                .tools(List.of(readVault))
                .guardrails(MAPPER.valueToTree(Map.of("tool_output", List.of(Map.of("blocked_keywords", List.of("restricted")))))));
            try {
                blockedOutput.run("Read the vault entry.");
                System.out.println("3. NOT BLOCKED");
            } catch (GuardrailViolationException error) {
                System.out.println("3. Rust guardrail rejected the tool output: " + violation(error));
            }
        }
    }
}
