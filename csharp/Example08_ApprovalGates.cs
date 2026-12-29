using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using Ish.Harness.Errors;
using Ish.Harness.Types;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 08: Interactive approval gates and state snapshots. A tool with RequiresApproval pauses the run with an
/// <see cref="ApprovalRequiredError"/> whose Details name the snapshot and the action; the snapshot is read back from
/// <see cref="Persistence"/>, and the run is repeated with the approved action as the per-run option approvedActions.
/// </summary>
public static class Example08_ApprovalGates
{
    public static async Task RunAsync()
    {
        var executions = 0;

        // 1. Define sensitive tools: the second one requires manual approval
        var listServices = new Tool("list_services", "List running services.", "",
            (_, _) => "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)");
        var restartCluster = new Tool("restart_cluster", "Restart a database cluster.", "cluster_name: string, force: boolean?",
            (args, _) =>
            {
                executions++;
                var force = (bool?)args["force"] == true ? "true" : "false";
                return $"Simulated restart of '{(string?)args["cluster_name"]}' with force={force}.";
            },
            requiresApproval: true);

        var restartArguments = new { cluster_name = "production-db" };
        var restartCall = Call("call_1", "restart_cluster", restartArguments);

        var directory = Directory.CreateTempSubdirectory("ish-approval-demo-");
        try
        {
            using var persistence = new Persistence(path: Path.Combine(directory.FullName, "approval.db"));

            // Scripted host model so the example runs offline. The approved re-run asks
            // for the same tool call again, then answers once the tool has run.
            var model = Scripted(
                Calls(restartCall),
                Calls(restartCall),
                Reply("The simulated restart is complete."));

            var prompt = "Execute restart_cluster for cluster_name='production-db'.";
            var agent = new Agent
            {
                Name = "ops_controller",
                Instructions = "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.",
                Tools = [listServices, restartCluster],
                Persistence = persistence,
                ModelHandler = (_, _) => model(),
            };

            Console.WriteLine("=== Example 08: Interactive Approval Gates & State Snapshots ===");
            Console.WriteLine($"User: {prompt}");

            string? savedSnapshotId = null;
            ToolInvocation? savedAction = null;
            try
            {
                // Execution will pause at restart_cluster because RequiresApproval is set
                var res = await agent.RunAsync(prompt);
                Console.WriteLine($"Agent answered without approval: {res.Content}");
            }
            catch (ApprovalRequiredError gate) when (gate.Details is { SnapshotId: not null, Action: not null })
            {
                var details = gate.Details!;
                savedSnapshotId = details.SnapshotId;
                savedAction = details.Action;
                Console.WriteLine("1. Approval gate triggered");
                Console.WriteLine($"   Reason: {details.Reason}");
                Console.WriteLine($"   Snapshot saved: {details.SnapshotId!.StartsWith("snap_", StringComparison.Ordinal).ToString().ToLowerInvariant()}");
                Console.WriteLine($"   Action: {details.Action!.Name}");
                Console.WriteLine($"   Arguments: {Canonical(details.Action.Arguments)}");
                Console.WriteLine($"   Tool executions so far: {executions}");
            }

            // 2. Inspect persisted snapshot in SQLite WAL
            if (savedSnapshotId is not null)
            {
                Console.WriteLine("2. Inspecting the persisted snapshot");
                var snap = await persistence.SnapshotAsync(savedSnapshotId);
                var payload = Json(snap.Payload)!;
                Console.WriteLine($"   Trace recorded: {(!string.IsNullOrEmpty((string?)payload["trace_id"])).ToString().ToLowerInvariant()}");
                Console.WriteLine($"   Status: {(string?)payload["status"]}");
                Console.WriteLine($"   Revision: {snap.Revision}");

                // 3. Re-run with the exact action a human approved
                Console.WriteLine("3. Re-running with the approved action");
                var res = await agent.RunAsync(prompt, approvedActions: [savedAction!]);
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
