using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Ish.Harness;
using Ish.Harness.Types;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 02: Durable workflows. A <see cref="Graph"/> of plain step functions run by <see cref="Workflow"/>: step
/// memoization on replay, then fan-out, map, a condition loop and reducers in an in-memory workflow.
/// </summary>
public static class Example02_Workflows
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 02: Durable Workflows ===");
        var directory = Directory.CreateTempSubdirectory("ish-workflow-demo-");
        try
        {
            await RunOnboarding(directory.FullName);
        }
        finally
        {
            directory.Delete(true);
        }
        await RunControlFlow();
    }

    private static async Task RunOnboarding(string directory)
    {
        var counts = new Dictionary<string, int> { ["fetch_user"] = 0, ["enrich_profile"] = 0, ["generate_report"] = 0 };
        string Summary() => string.Join(" ", counts.Select(p => $"{p.Key}={p.Value}"));

        // Rust runs the steps in order, feeding each output into the next step.
        using var graph = new Graph { Entry = "fetch_user" };
        // Step functions receive the workflow state and return the next state.
        void AddStep(string name, Action<JsonObject> update) => graph.AddNode(name, (state, _) =>
        {
            counts[name]++;
            update(state);
            return state;
        });
        AddStep("fetch_user", next => { next["name"] = "Ada Lovelace"; next["role"] = "Mathematician"; });
        AddStep("enrich_profile", next => { next["projects"] = new JsonArray("Analytical Engine", "First Algorithm"); next["verified"] = true; });
        AddStep("generate_report", next =>
        {
            var projects = string.Join(", ", next["projects"]!.AsArray().Select(p => (string?)p));
            next["report"] = $"Report for {(string?)next["name"]} ({(string?)next["role"]}): verified={((bool)next["verified"]!).ToString().ToLowerInvariant()}, projects={projects}";
        });
        graph.AddEdge("fetch_user", "enrich_profile");
        graph.AddEdge("enrich_profile", "generate_report");
        graph.AddEdge("generate_report", "END");

        using var workflow = new Workflow("wf_onboarding_ada_001") { Path = Path.Combine(directory, "workflow.db") };
        Console.WriteLine("PART 1: Durable onboarding pipeline with step memoization");
        var run1 = await workflow.RunGraphAsync(graph, new { user_id = "usr_ada" });
        Console.WriteLine($"Run 1 report: {(string?)Json(run1.State)!["report"]}");
        Console.WriteLine($"Step invocations after run 1: {Summary()}");
        var run2 = await workflow.RunGraphAsync(graph, new { user_id = "usr_ada" });
        Console.WriteLine($"Run 2 report: {(string?)Json(run2.State)!["report"]}");
        Console.WriteLine($"Step invocations after replay: {Summary()}");
    }

    private static async Task RunControlFlow()
    {
        Console.WriteLine("PART 2: Rust-routed fan-out, map, condition loop and replay");
        var calls = 0;
        // Each node function records its call, then returns its state update.
        Func<JsonObject, Cancellation, object> Step(Func<JsonObject, object> fn) => (state, _) =>
        {
            Interlocked.Increment(ref calls);
            return fn(state);
        };
        var noop = Step(_ => new { });

        using var graph = new Graph { Entry = "start", MaxSteps = 24 };
        graph.AddNode("start", noop);
        graph.AddNode("left", Step(_ => new { ordered = new[] { "left" }, sum = 1 }));
        graph.AddNode("right", Step(_ => new { ordered = new[] { "right" }, sum = 2 }));
        graph.AddNode("join", noop, join: true);
        graph.AddNode("map", Step(state => state["item"]!.DeepClone()),
            kind: NodeKind.MapFanOut, itemsPath: "items", outputKey: "mapped", maxConcurrency: 2);
        graph.AddNode("draft", Step(state => new { score = ((double?)state["score"] ?? 0) + 0.5 }), maxVisits: 4);
        graph.AddNode("verify", noop);
        graph.AddParallel("start", ["left", "right"]);
        graph.AddEdge("left", "join");
        graph.AddEdge("right", "join");
        graph.AddEdge("join", "map");
        graph.AddEdge("map", "draft");
        graph.AddEdge("draft", "verify");
        graph.AddBranch("verify", [new() { When = new ConditionCompare { Op = "lt", Path = "score", Value = 1.0 }, To = "draft" }], "END");
        graph.SetReducer("ordered", StateReducer.Append);
        graph.SetReducer("sum", StateReducer.Sum);

        using var workflow = new Workflow("wf-control-flow-example");
        var initial = new { items = new[] { "a", "b", "c" }, score = 0 };
        var first = await workflow.RunGraphAsync(graph, initial);
        var afterFirst = calls;
        var replay = await workflow.RunGraphAsync(graph, initial);
        if (Canonical(replay.State) != Canonical(first.State) || calls != afterFirst)
            throw new InvalidOperationException("Workflow replay changed state or called steps again.");
        Console.WriteLine($"Graph run: {Canonical(first.State)}");
        Console.WriteLine($"Replay callback additions: {calls - afterFirst}");
    }
}
