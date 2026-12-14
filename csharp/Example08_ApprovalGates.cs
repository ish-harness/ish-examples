using System;
using System.IO;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example08_ApprovalGates
{
    public static async Task RunAsync()
    {
        var executions = 0;

        // 1. Define sensitive tools that require manual approval
        var listServices = MakeTool("list_services", "List running services.",
            new { type = "object", properties = new { } },
            _ => "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)");
        var restartCluster = MakeTool("restart_cluster", "Restart a database cluster.",
            new
            {
                type = "object",
                properties = new { cluster_name = new { type = "string" }, force = new { type = "boolean" } },
                required = new[] { "cluster_name" },
            },
            args =>
            {
                executions++;
                var force = args.TryGetProperty("force", out var f) && f.ValueKind == JsonValueKind.True ? "True" : "False";
                return $"Simulated restart of '{args.GetProperty("cluster_name").GetString()}' with force={force}.";
            },
            requiresApproval: true);

        var restartArguments = new { cluster_name = "production-db" };
        var restartCall = Call("call_1", "restart_cluster", restartArguments);

        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var directory = Directory.CreateTempSubdirectory("ish-approval-demo-");
        try
        {
            using var persistence = new PersistenceStore(ish, new PersistenceCreateRequest { Path = Path.Combine(directory.FullName, "approval.db") });

            // Scripted host model so the example runs offline. The approved re-run asks
            // for the same tool call again, then answers once the tool has run.
            var model = Scripted(
                Calls(restartCall),
                Calls(restartCall),
                Reply("The simulated restart is complete."));
            AgentRequest BuildRequest(JsonElement? approvedActions = null) => new()
            {
                AgentName = "ops_controller",
                ModelProvider = model,
                Instructions = "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
                Tools = [listServices, restartCluster],
                PersistenceHandle = persistence.Handle,
                ApprovedActions = approvedActions,
            };
            var agent = new Agent(ish, BuildRequest());

            Console.WriteLine("=== Example 08: Interactive Approval Gates & State Snapshots ===");
            var prompt = "Execute restart_cluster for cluster_name='production-db'.";
            Console.WriteLine($"User: {prompt}");

            string? savedSnapshotId = null;
            try
            {
                // Execution will pause at restart_cluster because requires_approval is set
                var res = await agent.RunAsync(prompt);
                Console.WriteLine($"Agent answered without approval: {res.GetProperty("content").GetString()}");
            }
            catch (ApprovalRequiredException gate)
            {
                savedSnapshotId = gate.SnapshotId;
                var action = gate.Action!.Value;
                Console.WriteLine("1. Approval gate triggered");
                Console.WriteLine($"   Reason: {gate.Reason}");
                Console.WriteLine($"   Snapshot saved: {gate.SnapshotId!.StartsWith("snap_", StringComparison.Ordinal).ToString().ToLowerInvariant()}");
                Console.WriteLine($"   Action: {action.GetProperty("name").GetString()}");
                Console.WriteLine($"   Arguments: {Canonical(action.GetProperty("arguments"))}");
                Console.WriteLine($"   Tool executions so far: {executions}");
            }

            // 2. Inspect persisted snapshot in SQLite WAL
            if (savedSnapshotId is not null)
            {
                Console.WriteLine("2. Inspecting the persisted snapshot");
                var snap = persistence.GetSnapshot(new PersistenceSnapshotGetRequest { SnapshotId = savedSnapshotId });
                if (snap.Payload is not null)
                {
                    Console.WriteLine($"   Trace recorded: {(!string.IsNullOrEmpty(snap.Payload["trace_id"]?.ToString())).ToString().ToLowerInvariant()}");
                    Console.WriteLine($"   Status: {snap.Payload["status"]}");
                    Console.WriteLine($"   Revision: {snap.Revision}");
                }

                // 3. Re-run with the exact action a human approved
                Console.WriteLine("3. Re-running with the approved action");
                var approvedActions = JsonSerializer.SerializeToElement(new[] { new { name = "restart_cluster", arguments = restartArguments } });
                var res = await new Agent(ish, BuildRequest(approvedActions)).RunAsync(prompt);
                Console.WriteLine($"   Final Assistant Response: {res.GetProperty("content").GetString()}");
                Console.WriteLine($"   Tool executions: {executions}");
            }
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
