using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example02_Workflows
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 02: Durable Workflows ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var directory = Directory.CreateTempSubdirectory("ish-workflow-demo-");
        try
        {
            using (var persistence = new PersistenceStore(ish, new PersistenceCreateRequest { Path = Path.Combine(directory.FullName, "workflow.db") }))
            {
                await RunOnboarding(ish, persistence);
            }
            await RunControlFlow(ish);
        }
        finally
        {
            directory.Delete(true);
        }
    }

    private static async Task RunOnboarding(IshClient ish, PersistenceStore persistence)
    {
        var counts = new Dictionary<string, int> { ["fetch_user"] = 0, ["enrich_profile"] = 0, ["generate_report"] = 0 };
        string Summary() => string.Join(" ", counts.Select(p => $"{p.Key}={p.Value}"));
        // Step callbacks receive the workflow state and return the next state.
        Func<JsonElement, object?> Step(string name, Action<Dictionary<string, object?>> update) => state =>
        {
            counts[name]++;
            var next = JsonSerializer.Deserialize<Dictionary<string, object?>>(state.GetRawText())!;
            update(next);
            return next;
        };
        using var workflow = new DurableWorkflow(ish, "wf_onboarding_ada_001", persistence);
        // Rust runs the steps in order, feeding each output into the next step.
        workflow.Entry("fetch_user")
            .AddStep("fetch_user", Step("fetch_user", next => { next["name"] = "Ada Lovelace"; next["role"] = "Mathematician"; }))
            .AddStep("enrich_profile", Step("enrich_profile", next => { next["projects"] = new[] { "Analytical Engine", "First Algorithm" }; next["verified"] = true; }))
            .AddStep("generate_report", Step("generate_report", next =>
            {
                var projects = string.Join(", ", ((JsonElement)next["projects"]!).EnumerateArray().Select(p => p.GetString()));
                next["report"] = $"Report for {next["name"]} ({next["role"]}): verified={next["verified"]!.ToString()!.ToLowerInvariant()}, projects={projects}";
            }))
            .AddEdge("fetch_user", "enrich_profile")
            .AddEdge("enrich_profile", "generate_report")
            .AddEdge("generate_report", "END");

        Console.WriteLine("PART 1: Durable onboarding pipeline with step memoization");
        var run1 = await workflow.RunAsync(new { user_id = "usr_ada" });
        Console.WriteLine($"Run 1 report: {((JsonElement)run1.State!).GetProperty("report").GetString()}");
        Console.WriteLine($"Step invocations after run 1: {Summary()}");
        var run2 = await workflow.RunAsync(new { user_id = "usr_ada" });
        Console.WriteLine($"Run 2 report: {((JsonElement)run2.State!).GetProperty("report").GetString()}");
        Console.WriteLine($"Step invocations after replay: {Summary()}");
    }

    private static async Task RunControlFlow(IshClient client)
    {
        Console.WriteLine("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
        using var store = client.OpenStorageConnector(new PersistenceOpenConnectorRequest
        {
            Mode = PersistenceOpenConnectorRequestMode.Memory, Capacity = 128,
            OverflowPolicy = PersistenceOpenConnectorRequestOverflowPolicy.Reject,
        }, new MemoryConnector());
        var calls = 0;
        Func<JsonElement, object?> Step(Func<JsonElement, object?> fn) => state => { Interlocked.Increment(ref calls); return fn(state); };
        var noop = Step(_ => new { });
        using var workflow = new DurableWorkflow(client, "wf-control-flow-example", store);
        workflow.Entry("start").MaxSteps(24)
            .AddStep("start", noop)
            .AddStep("left", Step(_ => new { ordered = new[] { "left" }, sum = 1 }))
            .AddStep("right", Step(_ => new { ordered = new[] { "right" }, sum = 2 }))
            .AddJoinStep("join", noop)
            .AddMapStep("map", Step(state => { Thread.Sleep(2); return state.GetProperty("item").Clone(); }), "items", "mapped", 2)
            .AddStep("draft", Step(state => new { score = state.GetProperty("score").GetDouble() + 0.5 }), new WorkflowStepOptions { MaxVisits = 4 })
            .AddStep("verify", noop)
            .AddParallel("start", "left", "right")
            .AddEdge("left", "join").AddEdge("right", "join")
            .AddEdge("join", "map").AddEdge("map", "draft").AddEdge("draft", "verify")
            .AddConditional("verify", [new ConditionalBranch { When = Condition.Lt("score", 1), To = "draft" }], "END")
            .SetReducer("ordered", StateReducer.Append).SetReducer("sum", StateReducer.Sum);
        var initial = new { items = new[] { "a", "b", "c" }, score = 0 };
        var first = await workflow.RunAsync(initial);
        var afterFirst = calls;
        var replay = await workflow.RunAsync(initial);
        if (Canonical(replay.State) != Canonical(first.State) || calls != afterFirst)
            throw new InvalidOperationException("Workflow replay changed state or called steps again.");
        Console.WriteLine($"Connector-backed run: {Canonical(first.State)}");
        Console.WriteLine($"Replay callback additions: {calls - afterFirst}");
    }

    private sealed class MemoryConnector : IStorageConnector
    {
        private readonly ConcurrentDictionary<string, JsonElement> _rows = new();
        private static string Key(string collection, string key) => collection + "/" + key;
        public JsonElement? Get(string collection, string key) => _rows.TryGetValue(Key(collection, key), out var value) ? value.Clone() : null;
        public void Put(string collection, string key, JsonElement record) => _rows[Key(collection, key)] = record.Clone();
        public bool PutIf(string collection, string key, JsonElement record, ulong? expectedRevision)
        {
            var id = Key(collection, key);
            if (expectedRevision is null) return _rows.TryAdd(id, record.Clone());
            while (_rows.TryGetValue(id, out var current))
            {
                if (!current.TryGetProperty("revision", out var revision) || revision.GetUInt64() != expectedRevision.Value) return false;
                if (_rows.TryUpdate(id, record.Clone(), current)) return true;
            }
            return false;
        }
        public IReadOnlyList<JsonElement> Scan(string collection) => _rows.Where(p => p.Key.StartsWith(collection + "/", StringComparison.Ordinal)).Select(p => p.Value.Clone()).ToArray();
        public bool Delete(string collection, string key) => _rows.TryRemove(Key(collection, key), out _);
    }
}
