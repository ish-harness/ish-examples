using System;
using System.Collections.Concurrent;
using System.Linq;
using System.Text.Json;
using System.Collections.Generic;
using Ish.Harness;

namespace Ish.Examples;

public static class Example02_Workflows
{
    public static void Run()
    {
        Console.WriteLine("=== [02] ISH C# Durable Workflows & Checkpoint Replay ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var workflow = new DurableWorkflow(ish, "wf-data-pipeline-csharp");

        using var doc1 = JsonDocument.Parse("{\"text\":\"input data record batch 1\"}");
        var step1 = workflow.RunStep("extract_data", "crypto.sha256", doc1.RootElement, position: 0);
        var sha1 = step1.GetProperty("output").GetProperty("sha256").GetString();
        Console.WriteLine($"Step 1 (extract_data) Hash: {sha1}");

        using var doc2 = JsonDocument.Parse("{\"text\":\"transformed record batch 1\"}");
        var step2 = workflow.RunStep("transform_data", "crypto.sha256", doc2.RootElement, position: 1);
        var sha2 = step2.GetProperty("output").GetProperty("sha256").GetString();
        Console.WriteLine($"Step 2 (transform_data) Hash: {sha2}");

        var steps = workflow.Steps();
        Console.WriteLine($"Workflow steps persisted in WAL: {steps.Count} completed steps.");
        RunControlFlow(ish);
    }

    private static void RunControlFlow(IshClient client)
    {
        Console.WriteLine("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
        using var store = PersistenceStore.FromConnector(client, new MemoryConnector(), "Memory", 128, "Reject");
        using var wf = new DurableWorkflow(client, "wf-control-flow-example", store).Entry("start").MaxSteps(24)
            .AddStep("start", "noop").AddStep("left", "left").AddStep("right", "right")
            .AddJoinStep("join", "noop").AddMapStep("map", "map_item", "items", "mapped", 2)
            .AddStep("draft", "increment", JsonSerializer.SerializeToElement(new { max_visits = 4 }))
            .AddStep("verify", "noop").AddParallel("start", "left", "right")
            .AddEdge("left", "join").AddEdge("right", "join").AddEdge("join", "map")
            .AddEdge("map", "draft").AddEdge("draft", "verify");
        using var branches = JsonDocument.Parse("""[{"when":{"op":"lt","path":"score","value":1},"to":"draft"}]""");
        wf.AddConditional("verify", branches.RootElement, "END").SetReducer("ordered", "append").SetReducer("sum", "sum");
        var calls = new System.Collections.Concurrent.ConcurrentBag<string>();
        object? Handle(string name, JsonElement state)
        {
            calls.Add(name);
            if (name == "left") return new { ordered = new[] { "left" }, sum = 1 };
            if (name == "right") return new { ordered = new[] { "right" }, sum = 2 };
            if (name == "map_item") return state.GetProperty("item").Clone();
            if (name == "increment") return new { score = state.GetProperty("score").GetDouble() + 0.5 };
            return new { };
        }
        using var input = JsonDocument.Parse("""{"items":["a","b","c"],"score":0}""");
        var first = wf.Run(input.RootElement, Handle); var afterFirst = calls.Count;
        var replay = wf.Run(input.RootElement, Handle);
        if (replay.GetProperty("state").GetRawText() != first.GetProperty("state").GetRawText() || calls.Count != afterFirst)
            throw new InvalidOperationException("Workflow replay changed state or called steps again.");
        Console.WriteLine($"Connector-backed run: {first.GetProperty("state")}");
        Console.WriteLine($"Replay callback additions: {calls.Count - afterFirst}");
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
        public IReadOnlyList<JsonElement> QueryWide(string collection, JsonElement filters, string? orderBy, bool descending, ulong? limit) =>
            _rows.Where(pair => pair.Key.StartsWith(collection + "/", StringComparison.Ordinal))
                .Where(pair => filters.ValueKind != JsonValueKind.Object || filters.EnumerateObject().All(filter =>
                    pair.Value.TryGetProperty(filter.Name, out var actual) && actual.GetRawText() == filter.Value.GetRawText()))
                .Take(limit is null ? int.MaxValue : (int)Math.Min(limit.Value, (ulong)int.MaxValue))
                .Select(pair => pair.Value.Clone()).ToArray();
        public bool Delete(string collection, string key) => _rows.TryRemove(Key(collection, key), out _);
    }
}
