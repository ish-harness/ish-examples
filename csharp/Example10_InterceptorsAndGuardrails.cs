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
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var searchKnowledge = MakeTool("search_knowledge", "Find a short factual answer.",
            new { type = "object", properties = new { topic = new { type = "string" } }, required = new[] { "topic" } },
            args => $"Knowledge on {args.GetProperty("topic").GetString()}: quantum computing uses qubits.");
        var readVault = MakeTool("read_vault", "Read an entry from the vault.",
            new { type = "object", properties = new { entry = new { type = "string" } }, required = new[] { "entry" } },
            args => $"Vault entry {args.GetProperty("entry").GetString()}: restricted launch codes.");

        using var metrics = new MetricsInterceptor(ish);
        var events = new List<string>();
        var agent = new Agent(ish, new AgentRequest
        {
            AgentName = "secure_assistant",
            ModelProvider = Scripted(
                Calls(Call("call_1", "search_knowledge", new { topic = "quantum computing" })),
                Reply("Quantum computing uses qubits.")),
            Instructions = "Answer briefly using the supplied knowledge tool.",
            Tools = [searchKnowledge],
            Lifecycle = request =>
            {
                events.Add(request.TryGetProperty("event", out var name) ? name.GetString()! : "updated");
                return null;
            },
            LifecycleObservers = [metrics.Observer()],
            Guardrails = JsonSerializer.SerializeToElement(new
            {
                tool_input = new[] { new { blocked_keywords = new[] { "secret_key", "social security" } } },
                tool_output = new[] { new { blocked_keywords = new[] { "restricted" } } },
            }),
        });
        var result = await agent.RunAsync("Explain quantum computing.");
        Console.WriteLine("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
        Console.WriteLine($"   Assistant: {result.GetProperty("content").GetString()}");
        Console.WriteLine($"   Lifecycle events: {string.Join(", ", events)}");
        var snapshot = metrics.Metrics();
        Console.WriteLine($"   Rust metrics: {Canonical(new { calls = snapshot.Calls, errors = snapshot.Errors })}");

        var blockedInput = new Agent(ish, new AgentRequest
        {
            AgentName = "guardrail_input_check",
            ModelProvider = Scripted(Calls(Call("call_1", "search_knowledge", new { topic = "secret_key" }))),
            Tools = [searchKnowledge],
            Guardrails = JsonSerializer.SerializeToElement(new { tool_input = new[] { new { blocked_keywords = new[] { "secret_key" } } } }),
        });
        try
        {
            await blockedInput.RunAsync("Search for the supplied topic.");
            Console.WriteLine("2. NOT BLOCKED");
        }
        catch (GuardrailViolationException error)
        {
            Console.WriteLine($"2. Rust guardrail rejected the tool input: {Violation(error)}");
        }

        var blockedOutput = new Agent(ish, new AgentRequest
        {
            AgentName = "guardrail_output_check",
            ModelProvider = Scripted(Calls(Call("call_1", "read_vault", new { entry = "alpha" }))),
            Tools = [readVault],
            Guardrails = JsonSerializer.SerializeToElement(new { tool_output = new[] { new { blocked_keywords = new[] { "restricted" } } } }),
        });
        try
        {
            await blockedOutput.RunAsync("Read the vault entry.");
            Console.WriteLine("3. NOT BLOCKED");
        }
        catch (GuardrailViolationException error)
        {
            Console.WriteLine($"3. Rust guardrail rejected the tool output: {Violation(error)}");
        }
    }
}
