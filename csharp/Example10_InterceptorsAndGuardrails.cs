using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using Ish.Harness;
using Ish.Harness.Errors;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 10: Guardrails, metrics and lifecycle callbacks. An <see cref="Agent"/> runs with Rust guardrail rules, the
/// <see cref="Metrics"/> lifecycle observer and an OnLifecycle callback member; two more runs show a
/// <see cref="GuardrailViolationError"/> on a tool input and on a tool output.
/// </summary>
public static class Example10_InterceptorsAndGuardrails
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
        var searchKnowledge = new Tool("search_knowledge", "Find a short factual answer.", "topic: string",
            (args, _) => $"Knowledge on {(string?)args["topic"]}: quantum computing uses qubits.");
        var readVault = new Tool("read_vault", "Read an entry from the vault.", "entry: string",
            (args, _) => $"Vault entry {(string?)args["entry"]}: restricted launch codes.");

        using var metrics = new Metrics();
        var events = new List<string>();
        var observer = await metrics.ObserverAsync();
        var model = Scripted(
            Calls(Call("call_1", "search_knowledge", new { topic = "quantum computing" })),
            Reply("Quantum computing uses qubits."));
        var agent = new Agent
        {
            Name = "secure_assistant",
            Instructions = "Answer briefly using the supplied knowledge tool.",
            Tools = [searchKnowledge],
            LifecycleObservers = [observer],
            Guardrails = new()
            {
                ToolInput = [new() { BlockedKeywords = ["secret_key", "social security"] }],
                ToolOutput = [new() { BlockedKeywords = ["restricted"] }],
            },
            OnLifecycle = lifecycle =>
            {
                lock (events) events.Add(lifecycle.Event.Value);
                return null!;
            },
            ModelHandler = (_, _) => model(),
        };
        var result = await agent.RunAsync("Explain quantum computing.");
        Console.WriteLine("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Lifecycle events: {string.Join(", ", events)}");
        var snapshot = await metrics.SnapshotAsync();
        Console.WriteLine($"   Rust metrics: {Canonical(new { calls = snapshot.Calls, errors = snapshot.Errors })}");

        var inputModel = Scripted(Calls(Call("call_2", "search_knowledge", new { topic = "secret_key" })));
        var blockedInput = new Agent
        {
            Name = "guardrail_input_check",
            Tools = [searchKnowledge],
            Guardrails = new() { ToolInput = [new() { BlockedKeywords = ["secret_key"] }] },
            ModelHandler = (_, _) => inputModel(),
        };
        try
        {
            await blockedInput.RunAsync("Search for the supplied topic.");
            Console.WriteLine("2. NOT BLOCKED");
        }
        catch (GuardrailViolationError error)
        {
            Console.WriteLine($"2. Rust guardrail rejected the tool input: {error.Message}");
        }

        var outputModel = Scripted(Calls(Call("call_3", "read_vault", new { entry = "alpha" })));
        var blockedOutput = new Agent
        {
            Name = "guardrail_output_check",
            Tools = [readVault],
            Guardrails = new() { ToolOutput = [new() { BlockedKeywords = ["restricted"] }] },
            ModelHandler = (_, _) => outputModel(),
        };
        try
        {
            await blockedOutput.RunAsync("Read the vault entry.");
            Console.WriteLine("3. NOT BLOCKED");
        }
        catch (GuardrailViolationError error)
        {
            Console.WriteLine($"3. Rust guardrail rejected the tool output: {error.Message}");
        }
    }
}
