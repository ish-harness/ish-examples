package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.NullNode;
import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.AgentRunRequestGuardrails;
import io.github.ishharness.AgentRunRequestGuardrailsToolInputItem;
import io.github.ishharness.AgentRunRequestGuardrailsToolOutputItem;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.GuardrailViolationException;
import io.github.ishharness.HostTool;
import io.github.ishharness.IshClient;
import io.github.ishharness.LifecycleHandler;
import io.github.ishharness.MetricsCreateRequest;
import io.github.ishharness.MetricsInterceptor;
import io.github.ishharness.MetricsObserverRequest;
import io.github.ishharness.MetricsSnapshotRequest;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Example 10: Rust guardrails, metrics, and lifecycle callbacks.
 *
 * <p>Guardrail policy and metric aggregation run in Rust. The lifecycle handler is a host callback
 * invoked by the Rust runner for application-specific logging, and lifecycle_observers attaches the
 * Rust-backed MetricsInterceptor so Rust records the metrics itself.
 */
public final class Example10_InterceptorsAndGuardrails {
    private static final HostTool SEARCH_KNOWLEDGE = new HostTool(
        new ToolDescriptor()
            .withName("search_knowledge")
            .withDescription("Find a short factual answer.")
            .withParameters(object("""
                {"type": "object", "properties": {"topic": {"type": "string"}}, "required": ["topic"]}""")),
        ToolHandler.blocking((name, arguments, cancel) ->
            text("Knowledge on " + arguments.get("topic").asText() + ": quantum computing uses qubits.")));

    private static final HostTool READ_VAULT = new HostTool(
        new ToolDescriptor()
            .withName("read_vault")
            .withDescription("Read an entry from the vault.")
            .withParameters(object("""
                {"type": "object", "properties": {"entry": {"type": "string"}}, "required": ["entry"]}""")),
        ToolHandler.blocking((name, arguments, cancel) ->
            text("Vault entry " + arguments.get("entry").asText() + ": restricted launch codes.")));

    /** The Rust policy message; each SDK words the wrapper differently, so only the shared part is printed. */
    private static String violation(GuardrailViolationException error) {
        return error.getMessage().split("Content Policy Violation:", 2)[1].strip();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
        try (IshClient client = IshClient.open(new ClientOptions());
             MetricsInterceptor metrics = MetricsInterceptor.create(client, new MetricsCreateRequest())) {
            List<String> events = new CopyOnWriteArrayList<>();

            var observer = metrics.observer(new MetricsObserverRequest()).observer();
            AgentRunRequest request = new AgentRunRequest()
                .withAgentName("secure_assistant")
                .withSystemPrompt("Answer briefly using the supplied knowledge tool.")
                .withUserPrompt("Explain quantum computing.")
                .withLifecycleObservers(List.of(observer))
                .withGuardrails(new AgentRunRequestGuardrails()
                    .withToolInput(List.of(new AgentRunRequestGuardrailsToolInputItem()
                        .withBlockedKeywords(List.of("secret_key", "social security"))))
                    .withToolOutput(List.of(new AgentRunRequestGuardrailsToolOutputItem()
                        .withBlockedKeywords(List.of("restricted")))));
            AgentHandlers handlers = new AgentHandlers()
                .withTools(List.of(SEARCH_KNOWLEDGE))
                .withLifecycle(LifecycleHandler.blocking((lifecycle, cancel) -> {
                    events.add(lifecycle.event().orElseThrow().value());
                    return NullNode.instance;
                }))
                .withModel(scripted(
                    calls(call("search_knowledge", Map.of("topic", "quantum computing"))),
                    reply("Quantum computing uses qubits.")));
            var result = client.agentRun(request, handlers, null);
            System.out.println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
            System.out.println("   Assistant: " + result.content());
            System.out.println("   Lifecycle events: " + String.join(", ", events));
            var snapshot = metrics.snapshot(new MetricsSnapshotRequest());
            System.out.println("   Rust metrics: " + canonical(Map.of("calls", snapshot.calls(), "errors", snapshot.errors())));

            AgentRunRequest blockedInput = new AgentRunRequest()
                .withAgentName("guardrail_input_check")
                .withUserPrompt("Search for the supplied topic.")
                .withGuardrails(new AgentRunRequestGuardrails()
                    .withToolInput(List.of(new AgentRunRequestGuardrailsToolInputItem().withBlockedKeywords(List.of("secret_key")))));
            try {
                client.agentRun(blockedInput, new AgentHandlers()
                    .withTools(List.of(SEARCH_KNOWLEDGE))
                    .withModel(scripted(calls(call("search_knowledge", Map.of("topic", "secret_key"))))), null);
                System.out.println("2. NOT BLOCKED");
            } catch (GuardrailViolationException error) {
                System.out.println("2. Rust guardrail rejected the tool input: " + violation(error));
            }

            AgentRunRequest blockedOutput = new AgentRunRequest()
                .withAgentName("guardrail_output_check")
                .withUserPrompt("Read the vault entry.")
                .withGuardrails(new AgentRunRequestGuardrails()
                    .withToolOutput(List.of(new AgentRunRequestGuardrailsToolOutputItem().withBlockedKeywords(List.of("restricted")))));
            try {
                client.agentRun(blockedOutput, new AgentHandlers()
                    .withTools(List.of(READ_VAULT))
                    .withModel(scripted(calls(call("read_vault", Map.of("entry", "alpha"))))), null);
                System.out.println("3. NOT BLOCKED");
            } catch (GuardrailViolationException error) {
                System.out.println("3. Rust guardrail rejected the tool output: " + violation(error));
            }
        }
    }
}
