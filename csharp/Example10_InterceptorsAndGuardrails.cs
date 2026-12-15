using System;
using System.Collections.Generic;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example10_InterceptorsAndGuardrails
{
    // Each SDK words the wrapper differently; the Rust policy message is the shared part.
    private static string Violation(Exception error) => error.Message.Split("Content Policy Violation:")[1].Trim();

    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
        using var client = await IshClient.OpenAsync(new ClientOptions());
        var searchKnowledge = MakeTool("search_knowledge", "Find a short factual answer.",
            new { type = "object", properties = new { topic = new { type = "string" } }, required = new[] { "topic" } },
            args => $"Knowledge on {args.GetProperty("topic").GetString()}: quantum computing uses qubits.");
        var readVault = MakeTool("read_vault", "Read an entry from the vault.",
            new { type = "object", properties = new { entry = new { type = "string" } }, required = new[] { "entry" } },
            args => $"Vault entry {args.GetProperty("entry").GetString()}: restricted launch codes.");

        using var metrics = await MetricsInterceptor.CreateAsync(client, new MetricsCreateRequest());
        var events = new List<string>();
        var observer = (await metrics.ObserverAsync(new MetricsObserverRequest())).Observer;
        var request = new AgentRunRequest
        {
            AgentName = "secure_assistant",
            SystemPrompt = "Answer briefly using the supplied knowledge tool.",
            UserPrompt = "Explain quantum computing.",
            LifecycleObservers = [observer],
            Guardrails = new AgentRunRequestGuardrails
            {
                ToolInput = [new AgentRunRequestGuardrailsToolInputItem { BlockedKeywords = ["secret_key", "social security"] }],
                ToolOutput = [new AgentRunRequestGuardrailsToolOutputItem { BlockedKeywords = ["restricted"] }],
            },
        };
        var handlers = new AgentHandlers
        {
            Tools = [searchKnowledge],
            Lifecycle = LifecycleHandler.Blocking((lifecycle, _) =>
            {
                lock (events) events.Add(lifecycle.Event!.Value.Value);
                return JsonSerializer.SerializeToElement<object?>(null);
            }),
            Model = Scripted(
                Calls(Call("search_knowledge", new { topic = "quantum computing" })),
                Reply("Quantum computing uses qubits.")),
        };
        var result = await client.AgentRunAsync(request, handlers);
        Console.WriteLine("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Lifecycle events: {string.Join(", ", events)}");
        var snapshot = await metrics.SnapshotAsync(new MetricsSnapshotRequest());
        Console.WriteLine($"   Rust metrics: {Canonical(new { calls = snapshot.Calls, errors = snapshot.Errors })}");

        var blockedInput = new AgentRunRequest
        {
            AgentName = "guardrail_input_check",
            UserPrompt = "Search for the supplied topic.",
            Guardrails = new AgentRunRequestGuardrails
            {
                ToolInput = [new AgentRunRequestGuardrailsToolInputItem { BlockedKeywords = ["secret_key"] }],
            },
        };
        try
        {
            await client.AgentRunAsync(blockedInput, new AgentHandlers
            {
                Tools = [searchKnowledge],
                Model = Scripted(Calls(Call("search_knowledge", new { topic = "secret_key" }))),
            });
            Console.WriteLine("2. NOT BLOCKED");
        }
        catch (GuardrailViolationException error)
        {
            Console.WriteLine($"2. Rust guardrail rejected the tool input: {Violation(error)}");
        }

        var blockedOutput = new AgentRunRequest
        {
            AgentName = "guardrail_output_check",
            UserPrompt = "Read the vault entry.",
            Guardrails = new AgentRunRequestGuardrails
            {
                ToolOutput = [new AgentRunRequestGuardrailsToolOutputItem { BlockedKeywords = ["restricted"] }],
            },
        };
        try
        {
            await client.AgentRunAsync(blockedOutput, new AgentHandlers
            {
                Tools = [readVault],
                Model = Scripted(Calls(Call("read_vault", new { entry = "alpha" }))),
            });
            Console.WriteLine("3. NOT BLOCKED");
        }
        catch (GuardrailViolationException error)
        {
            Console.WriteLine($"3. Rust guardrail rejected the tool output: {Violation(error)}");
        }
    }
}
