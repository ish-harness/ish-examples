using System;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;

namespace Ish.Examples;

public static class Example08_ApprovalGates
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== [08] ISH C# Durable Approval Gates & Resumption ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var workflow = new DurableWorkflow(ish, "wf-deploy-csharp");
        using var inputDoc = JsonDocument.Parse("{\"target\":\"cluster-us-east\"}");

        string? snapshotId = null;
        try
        {
            await workflow.RunHostStepAsync("deploy", inputDoc.RootElement, (input, token) =>
            {
                return Task.FromResult(input.Clone());
            }, new HostDurableStepOptions(Position: 0, RequiresApproval: true));
        }
        catch (WorkflowStepApprovalRequiredException ex)
        {
            snapshotId = ex.SnapshotId;
            Console.WriteLine($"Caught approval gate: Step '{ex.StepName}', Snapshot '{snapshotId}'");
        }

        if (snapshotId != null)
        {
            workflow.Approve(snapshotId);
            Console.WriteLine("Approval successfully recorded in native durability store.");

            var res = await workflow.RunHostStepAsync("deploy", inputDoc.RootElement, (input, token) =>
            {
                return Task.FromResult(input.Clone());
            }, new HostDurableStepOptions(Position: 0, RequiresApproval: true));
            Console.WriteLine("Step resumed after approval successfully!");
        }
    }
}
