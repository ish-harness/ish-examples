using System;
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
        using var client = await IshClient.OpenAsync(new ClientOptions());
        var directory = Directory.CreateTempSubdirectory("ish-workflow-demo-");
        try
        {
            await RunOnboarding(client, directory.FullName);
        }
        finally
        {
            directory.Delete(true);
        }
        await RunControlFlow(client);
    }

    private static void AddStep(WorkflowGraphBuilder builder, string id, bool? join = null, long? maxVisits = null) =>
        builder.AddNode(new WorkflowGraphAddNodeRequest
        {
            Node = new WorkflowGraphAddNodeRequestNode { Id = id, Kind = WorkflowGraphAddNodeRequestNodeKind.Step, Handler = id, Join = join, MaxVisits = maxVisits },
        });

    private static void AddEdge(WorkflowGraphBuilder builder, string from, string to) =>
        builder.AddEdge(new WorkflowGraphAddEdgeRequest { From = from, To = to });

    /// <summary>The built graph is a JSON object; the run request takes it typed.</summary>
    private static WorkflowGraph Graph(WorkflowGraphBuilder builder) =>
        JsonSerializer.Deserialize<WorkflowGraph>(JsonSerializer.Serialize(builder.Build(new WorkflowGraphBuildRequest()).Graph))!;

    private static async Task RunOnboarding(IshClient client, string directory)
    {
        var counts = new Dictionary<string, int> { ["fetch_user"] = 0, ["enrich_profile"] = 0, ["generate_report"] = 0 };
        string Summary() => string.Join(" ", counts.Select(p => $"{p.Key}={p.Value}"));
        // Step handlers receive the step name and the workflow state and return the next state.
        ToolHandler Step(string name, Action<Dictionary<string, object?>> update) => ToolHandler.Blocking((_, state, _) =>
        {
            counts[name]++;
            var next = JsonSerializer.Deserialize<Dictionary<string, object?>>(state.GetRawText())!;
            update(next);
            return JsonSerializer.SerializeToElement(next);
        });
        var handlers = new Dictionary<string, ToolHandler>
        {
            ["fetch_user"] = Step("fetch_user", next => { next["name"] = "Ada Lovelace"; next["role"] = "Mathematician"; }),
            ["enrich_profile"] = Step("enrich_profile", next => { next["projects"] = new[] { "Analytical Engine", "First Algorithm" }; next["verified"] = true; }),
            ["generate_report"] = Step("generate_report", next =>
            {
                var projects = string.Join(", ", ((JsonElement)next["projects"]!).EnumerateArray().Select(p => p.GetString()));
                next["report"] = $"Report for {next["name"]} ({next["role"]}): verified={next["verified"]!.ToString()!.ToLowerInvariant()}, projects={projects}";
            }),
        };

        // Rust runs the steps in order, feeding each output into the next step.
        WorkflowGraph graph;
        using (var builder = await Task.Run(() => WorkflowGraphBuilder.Create(client, new WorkflowGraphCreateRequest { Entry = "fetch_user" })))
        {
            foreach (var step in new[] { "fetch_user", "enrich_profile", "generate_report" }) AddStep(builder, step);
            AddEdge(builder, "fetch_user", "enrich_profile");
            AddEdge(builder, "enrich_profile", "generate_report");
            AddEdge(builder, "generate_report", "END");
            graph = Graph(builder);
        }

        using var workflow = await DurableWorkflow.CreateAsync(client,
            new PersistenceCreateRequest { Path = Path.Combine(directory, "workflow.db") },
            new DurableWorkflowOptions { WorkflowId = "wf_onboarding_ada_001" });
        Console.WriteLine("PART 1: Durable onboarding pipeline with step memoization");
        var request = new WorkflowGraphRunRequest { Graph = graph, InitialState = JsonSerializer.SerializeToElement(new { user_id = "usr_ada" }) };
        var run1 = await workflow.RunGraphAsync(request, handlers);
        Console.WriteLine($"Run 1 report: {run1.State.GetProperty("report").GetString()}");
        Console.WriteLine($"Step invocations after run 1: {Summary()}");
        var run2 = await workflow.RunGraphAsync(request, handlers);
        Console.WriteLine($"Run 2 report: {run2.State.GetProperty("report").GetString()}");
        Console.WriteLine($"Step invocations after replay: {Summary()}");
    }

    private static async Task RunControlFlow(IshClient client)
    {
        Console.WriteLine("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
        var connector = new MemoryConnector();
        using var store = await client.OpenPersistenceConnectorAsync(
            new PersistenceOpenConnectorRequest { Mode = PersistenceOpenConnectorRequestMode.Memory },
            StorageHandler.Blocking((request, _) => connector.Handle(request)));
        var calls = 0;
        ToolHandler Step(Func<JsonElement, object?> fn) => ToolHandler.Blocking((_, state, _) =>
        {
            Interlocked.Increment(ref calls);
            return JsonSerializer.SerializeToElement(fn(state));
        });
        var noop = Step(_ => new { });
        var handlers = new Dictionary<string, ToolHandler>
        {
            ["start"] = noop,
            ["left"] = Step(_ => new { ordered = new[] { "left" }, sum = 1 }),
            ["right"] = Step(_ => new { ordered = new[] { "right" }, sum = 2 }),
            ["join"] = noop,
            ["map"] = Step(state => state.GetProperty("item").Clone()),
            ["draft"] = Step(state => new { score = (state.TryGetProperty("score", out var score) ? score.GetDouble() : 0) + 0.5 }),
            ["verify"] = noop,
        };

        WorkflowGraph graph;
        using (var builder = WorkflowGraphBuilder.Create(client, new WorkflowGraphCreateRequest { Entry = "start", MaxSteps = 24 }))
        {
            AddStep(builder, "start");
            AddStep(builder, "left");
            AddStep(builder, "right");
            AddStep(builder, "join", join: true);
            builder.AddNode(new WorkflowGraphAddNodeRequest
            {
                Node = new WorkflowGraphAddNodeRequestNode
                {
                    Id = "map", Kind = WorkflowGraphAddNodeRequestNodeKind.MapFanOut, Handler = "map",
                    ItemsPath = "items", OutputKey = "mapped", MaxConcurrency = 2,
                },
            });
            AddStep(builder, "draft", maxVisits: 4);
            AddStep(builder, "verify");
            builder.AddParallel(new WorkflowGraphAddParallelRequest { From = "start", Targets = ["left", "right"] });
            AddEdge(builder, "left", "join");
            AddEdge(builder, "right", "join");
            AddEdge(builder, "join", "map");
            AddEdge(builder, "map", "draft");
            AddEdge(builder, "draft", "verify");
            builder.AddConditional(new WorkflowGraphAddConditionalRequest
            {
                From = "verify",
                Branches = [new ConditionalBranch { When = new ConditionCompare { Op = new ConditionCompareOp("lt"), Path = "score", Value = JsonSerializer.SerializeToElement(1.0) }, To = "draft" }],
                Default = "END",
            });
            builder.SetReducer(new WorkflowGraphSetReducerRequest { Field = "ordered", Reducer = WorkflowGraphSetReducerRequestReducer.Append });
            builder.SetReducer(new WorkflowGraphSetReducerRequest { Field = "sum", Reducer = WorkflowGraphSetReducerRequestReducer.Sum });
            graph = Graph(builder);
        }

        using var workflow = DurableWorkflow.Borrow(client, store.HandleId(), new DurableWorkflowOptions { WorkflowId = "wf-control-flow-example" });
        var request = new WorkflowGraphRunRequest { Graph = graph, InitialState = JsonSerializer.SerializeToElement(new { items = new[] { "a", "b", "c" }, score = 0 }) };
        var first = await workflow.RunGraphAsync(request, handlers);
        var afterFirst = calls;
        var replay = await workflow.RunGraphAsync(request, handlers);
        if (Canonical(replay.State) != Canonical(first.State) || calls != afterFirst)
            throw new InvalidOperationException("Workflow replay changed state or called steps again.");
        Console.WriteLine($"Connector-backed run: {Canonical(first.State)}");
        Console.WriteLine($"Replay callback additions: {calls - afterFirst}");
    }

    /// <summary>Example host storage adapter; Rust retains WAL and workflow semantics.</summary>
    private sealed class MemoryConnector
    {
        private readonly Dictionary<(string, string), JsonElement> _rows = new();
        private readonly object _lock = new();

        public JsonElement Handle(StorageRequest request)
        {
            // Dispatch on the request's op string: get, put, put_if, query or delete. The typed
            // request is read back as JSON because get and delete have identical shapes.
            var call = JsonSerializer.SerializeToElement((object)request);
            string Text(string name) => call.GetProperty(name).GetString()!;
            lock (_lock)
            {
                switch (Text("op"))
                {
                    case "get":
                        return _rows.TryGetValue((Text("collection"), Text("key")), out var row) ? row : JsonSerializer.SerializeToElement<object?>(null);
                    case "put":
                        _rows[(Text("collection"), Text("key"))] = call.GetProperty("record").Clone();
                        return JsonSerializer.SerializeToElement<object?>(null);
                    case "put_if":
                    {
                        var id = (Text("collection"), Text("key"));
                        JsonElement? revision = _rows.TryGetValue(id, out var current) && current.TryGetProperty("revision", out var r) ? r : null;
                        JsonElement? expected = call.TryGetProperty("expected_revision", out var e) && e.ValueKind != JsonValueKind.Null ? e : null;
                        if (revision?.GetRawText() != expected?.GetRawText()) return JsonSerializer.SerializeToElement(false);
                        _rows[id] = call.GetProperty("record").Clone();
                        return JsonSerializer.SerializeToElement(true);
                    }
                    case "query":
                    {
                        var collection = Text("collection");
                        var filters = call.TryGetProperty("filters", out var f) && f.ValueKind == JsonValueKind.Object ? f.EnumerateObject().ToList() : [];
                        var rows = _rows.Where(p => p.Key.Item1 == collection
                                && filters.All(x => p.Value.TryGetProperty(x.Name, out var v) && v.GetRawText() == x.Value.GetRawText()))
                            .Select(p => p.Value).ToList();
                        if (call.TryGetProperty("order_by", out var order) && order.ValueKind == JsonValueKind.String)
                        {
                            var name = order.GetString()!;
                            var descending = call.TryGetProperty("descending", out var d) && d.ValueKind == JsonValueKind.True;
                            Func<JsonElement, string> sortKey = row => row.TryGetProperty(name, out var v) ? v.GetRawText() : "";
                            rows = (descending ? rows.OrderByDescending(sortKey, StringComparer.Ordinal) : rows.OrderBy(sortKey, StringComparer.Ordinal)).ToList();
                        }
                        if (call.TryGetProperty("limit", out var limit) && limit.ValueKind == JsonValueKind.Number) rows = rows.Take(limit.GetInt32()).ToList();
                        return JsonSerializer.SerializeToElement(rows);
                    }
                    case "delete":
                        return JsonSerializer.SerializeToElement(_rows.Remove((Text("collection"), Text("key"))));
                }
            }
            throw new InvalidOperationException($"unsupported storage request: {call.GetRawText()}");
        }
    }
}
