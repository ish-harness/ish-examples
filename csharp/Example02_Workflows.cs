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
        using var store = new PersistenceStore(ish);
        const string workflowId = "wf-data-pipeline-csharp";

        var step1 = ish.WorkflowRunStep(new WorkflowRunStepRequest
        {
            Handle = store.Handle, WorkflowId = workflowId, StepName = "extract_data", Operation = "crypto.sha256",
            Input = new { text = "input data record batch 1" }, Position = 0,
        });
        var sha1 = ((JsonElement)step1.Output!).GetProperty("sha256").GetString();
        Console.WriteLine($"Step 1 (extract_data) Hash: {sha1}");

        var step2 = ish.WorkflowRunStep(new WorkflowRunStepRequest
        {
            Handle = store.Handle, WorkflowId = workflowId, StepName = "transform_data", Operation = "crypto.sha256",
            Input = new { text = "transformed record batch 1" }, Position = 1,
        });
        var sha2 = ((JsonElement)step2.Output!).GetProperty("sha256").GetString();
        Console.WriteLine($"Step 2 (transform_data) Hash: {sha2}");

        var steps = store.GetWorkflowSteps(new PersistenceWorkflowStepsRequest { WorkflowId = workflowId }).Steps;
        Console.WriteLine($"Workflow steps persisted in WAL: {steps.Count} completed steps.");
        RunControlFlow(ish);
    }

    private static void RunControlFlow(IshClient client)
    {
        Console.WriteLine("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
        using var store = client.OpenStorageConnector(new PersistenceOpenConnectorRequest
        {
            Mode = PersistenceOpenConnectorRequestMode.Memory, Capacity = 128,
            OverflowPolicy = PersistenceOpenConnectorRequestOverflowPolicy.Reject,
        }, new MemoryConnector());
        var graph = new WorkflowGraphBuilder().Entry("start").MaxSteps(24)
            .AddStep("start", "noop").AddStep("left", "left").AddStep("right", "right")
            .AddNode(new GraphNode { Id = "join", Handler = "noop", Kind = GraphNodeKind.Step, Join = true })
            .AddNode(new GraphNode { Id = "map", Handler = "map_item", Kind = GraphNodeKind.MapFanOut, ItemsPath = "items", OutputKey = "mapped", MaxConcurrency = 2 })
            .AddNode(new GraphNode { Id = "draft", Handler = "increment", Kind = GraphNodeKind.Step, MaxVisits = 4 })
            .AddStep("verify", "noop").AddParallelEdge("start", "left", "right")
            .AddEdge("left", "join").AddEdge("right", "join").AddEdge("join", "map")
            .AddEdge("map", "draft").AddEdge("draft", "verify")
            .SetConditionalEdge("verify", new ConditionalEdges
            {
                Branches = [new ConditionalBranch { When = Condition.Lt("score", 1), To = "draft" }],
                Default = "END",
            })
            .SetReducer("ordered", StateReducer.Append).SetReducer("sum", StateReducer.Sum)
            .Build();
        var calls = new ConcurrentBag<string>();
        object? Handle(string name, JsonElement state)
        {
            calls.Add(name);
            if (name == "left") return new { ordered = new[] { "left" }, sum = 1 };
            if (name == "right") return new { ordered = new[] { "right" }, sum = 2 };
            if (name == "map_item") return state.GetProperty("item").Clone();
            if (name == "increment") return new { score = state.GetProperty("score").GetDouble() + 0.5 };
            return new { };
        }
        var request = new WorkflowGraphRunRequest
        {
            Handle = store.Handle, WorkflowId = "wf-control-flow-example", Graph = graph,
            InitialState = new { items = new[] { "a", "b", "c" }, score = 0 },
        };
        var first = client.WorkflowGraphRunHandlers(request, null, Handle); var afterFirst = calls.Count;
        var replay = client.WorkflowGraphRunHandlers(request, null, Handle);
        var firstState = (JsonElement)first.State!;
        if (((JsonElement)replay.State!).GetRawText() != firstState.GetRawText() || calls.Count != afterFirst)
            throw new InvalidOperationException("Workflow replay changed state or called steps again.");
        Console.WriteLine($"Connector-backed run: {firstState}");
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
        public IReadOnlyList<JsonElement> Scan(string collection) => _rows.Where(p => p.Key.StartsWith(collection + "/", StringComparison.Ordinal)).Select(p => p.Value.Clone()).ToArray();
        public bool Delete(string collection, string key) => _rows.TryRemove(Key(collection, key), out _);
    }
}
