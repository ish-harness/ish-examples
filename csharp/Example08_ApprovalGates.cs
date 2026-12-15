using System;
using System.Collections.Generic;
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

        // 1. Define sensitive tools: the second one requires manual approval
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
                var force = args.TryGetProperty("force", out var f) && f.ValueKind == JsonValueKind.True ? "true" : "false";
                return $"Simulated restart of '{args.GetProperty("cluster_name").GetString()}' with force={force}.";
            },
            requiresApproval: true);

        var restartArguments = new { cluster_name = "production-db" };
        var restartCall = Call("restart_cluster", restartArguments);

        using var client = await IshClient.OpenAsync(new ClientOptions());
        var directory = Directory.CreateTempSubdirectory("ish-approval-demo-");
        try
        {
            using var persistence = await PersistenceStore.CreateAsync(client, new PersistenceCreateRequest { Path = Path.Combine(directory.FullName, "approval.db") });

            // Scripted host model so the example runs offline. The approved re-run asks
            // for the same tool call again, then answers once the tool has run.
            var model = Scripted(
                Calls(restartCall),
                Calls(restartCall),
                Reply("The simulated restart is complete."));

            var prompt = "Execute restart_cluster for cluster_name='production-db'.";
            var request = new AgentRunRequest
            {
                AgentName = "ops_controller",
                SystemPrompt = "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
                UserPrompt = prompt,
                PersistenceHandle = persistence.HandleId(),
            };
            var handlers = new AgentHandlers { Tools = [listServices, restartCluster], Model = model };

            Console.WriteLine("=== Example 08: Interactive Approval Gates & State Snapshots ===");
            Console.WriteLine($"User: {prompt}");

            string? savedSnapshotId = null;
            try
            {
                // Execution will pause at restart_cluster because requires_approval is set
                var res = await client.AgentRunAsync(request, handlers);
                Console.WriteLine($"Agent answered without approval: {res.Content}");
            }
            catch (ApprovalRequiredException gate)
            {
                var details = gate.TypedDetails();
                savedSnapshotId = details.SnapshotId;
                Console.WriteLine("1. Approval gate triggered");
                Console.WriteLine($"   Reason: {details.Reason}");
                Console.WriteLine($"   Snapshot saved: {details.SnapshotId!.StartsWith("snap_", StringComparison.Ordinal).ToString().ToLowerInvariant()}");
                Console.WriteLine($"   Action: {details.Action!["name"].GetString()}");
                Console.WriteLine($"   Arguments: {Canonical(details.Action["arguments"])}");
                Console.WriteLine($"   Tool executions so far: {executions}");
            }

            // 2. Inspect persisted snapshot in SQLite WAL
            if (savedSnapshotId is not null)
            {
                Console.WriteLine("2. Inspecting the persisted snapshot");
                var snap = await persistence.GetSnapshotAsync(new PersistenceSnapshotGetRequest { SnapshotId = savedSnapshotId });
                Console.WriteLine($"   Trace recorded: {(!string.IsNullOrEmpty(snap.Payload!["trace_id"].GetString())).ToString().ToLowerInvariant()}");
                Console.WriteLine($"   Status: {snap.Payload["status"].GetString()}");
                Console.WriteLine($"   Revision: {snap.Revision}");

                // 3. Re-run with the exact action a human approved
                Console.WriteLine("3. Re-running with the approved action");
                var approved = new AgentRunRequest
                {
                    AgentName = "ops_controller",
                    SystemPrompt = request.SystemPrompt,
                    UserPrompt = prompt,
                    PersistenceHandle = persistence.HandleId(),
                    ApprovedActions =
                    [
                        new AgentRunRequestApprovedActionsItem
                        {
                            Name = "restart_cluster",
                            Arguments = JsonSerializer.SerializeToElement(restartArguments).Deserialize<Dictionary<string, JsonElement>>(),
                        },
                    ],
                };
                var res = await client.AgentRunAsync(approved, handlers);
                Console.WriteLine($"   Final Assistant Response: {res.Content}");
                Console.WriteLine($"   Tool executions: {executions}");
            }
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
