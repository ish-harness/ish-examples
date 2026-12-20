package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import io.github.ishharness.errors.GuardrailViolationError;
import io.github.ishharness.types.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Example 10: Rust guardrails, metrics, and lifecycle callbacks.
 *
 * <p>Guardrail policy and metric aggregation run in Rust. The agent's onLifecycle member is a host
 * function invoked by the Rust runner for application-specific logging, and lifecycleObservers attaches
 * the Rust-backed Metrics observer so Rust records the metrics itself.
 */
public final class Example10_InterceptorsAndGuardrails {
    static Object searchKnowledge(ObjectNode arguments, Cancellation cancellation) {
        return "Knowledge on " + arguments.get("topic").asText() + ": quantum computing uses qubits.";
    }

    static Object readVault(ObjectNode arguments, Cancellation cancellation) {
        return "Vault entry " + arguments.get("entry").asText() + ": restricted launch codes.";
    }

    /** The lifecycle callback's work: remember the event name. */
    private static Object record(List<String> events, String event) {
        events.add(event);
        return NullNode.instance;
    }

    private static final Tool SEARCH_KNOWLEDGE = new Tool("search_knowledge", "Find a short factual answer.", "topic: string",
        Example10_InterceptorsAndGuardrails::searchKnowledge);

    private static final Tool READ_VAULT = new Tool("read_vault", "Read an entry from the vault.", "entry: string",
        Example10_InterceptorsAndGuardrails::readVault);

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
        try (Metrics metrics = new Metrics()) {
            List<String> events = new CopyOnWriteArrayList<>();

            var model = scripted(
                calls(call("call_1", "search_knowledge", Map.of("topic", "quantum computing"))),
                reply("Quantum computing uses qubits."));
            var agent = new Agent()
                .withName("secure_assistant")
                .withInstructions("Answer briefly using the supplied knowledge tool.")
                .withTools(List.of(SEARCH_KNOWLEDGE))
                .withLifecycleObservers(List.of(metrics.observer()))
                .withGuardrails(new GuardrailSet()
                    .withToolInput(List.of(new GuardrailRules()
                        .withBlockedKeywords(List.of("secret_key", "social security"))))
                    .withToolOutput(List.of(new GuardrailRules()
                        .withBlockedKeywords(List.of("restricted")))))
                .withOnLifecycle(lifecycle -> record(events, lifecycle.getEvent().value()))
                .withModelHandler(model::answer);
            var result = agent.run("Explain quantum computing.");
            System.out.println("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
            System.out.println("   Assistant: " + result.getContent());
            System.out.println("   Lifecycle events: " + String.join(", ", events));
            var snapshot = metrics.snapshot();
            System.out.println("   Rust metrics: " + canonical(Map.of("calls", snapshot.getCalls(), "errors", snapshot.getErrors())));

            var blockedInput = new Agent()
                .withName("guardrail_input_check")
                .withTools(List.of(SEARCH_KNOWLEDGE))
                .withGuardrails(new GuardrailSet()
                    .withToolInput(List.of(new GuardrailRules().withBlockedKeywords(List.of("secret_key")))))
                .withModelHandler(scripted(calls(call("call_2", "search_knowledge", Map.of("topic", "secret_key"))))::answer);
            try {
                blockedInput.run("Search for the supplied topic.");
                System.out.println("2. NOT BLOCKED");
            } catch (GuardrailViolationError error) {
                System.out.println("2. Rust guardrail rejected the tool input: " + error.getMessage());
            }

            var blockedOutput = new Agent()
                .withName("guardrail_output_check")
                .withTools(List.of(READ_VAULT))
                .withGuardrails(new GuardrailSet()
                    .withToolOutput(List.of(new GuardrailRules().withBlockedKeywords(List.of("restricted")))))
                .withModelHandler(scripted(calls(call("call_3", "read_vault", Map.of("entry", "alpha"))))::answer);
            try {
                blockedOutput.run("Read the vault entry.");
                System.out.println("3. NOT BLOCKED");
            } catch (GuardrailViolationError error) {
                System.out.println("3. Rust guardrail rejected the tool output: " + error.getMessage());
            }
        }
    }
}
