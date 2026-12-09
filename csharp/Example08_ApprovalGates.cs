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
        using var store = new PersistenceStore(ish);
        using var inputDoc = JsonDocument.Parse("{\"target\":\"cluster-us-east\"}");
        // Rust now requires an explicit step key; derive the same position-based key Rust uses.
        var stepKey = ish.WorkflowStepKey(new WorkflowStepKeyRequest { StepName = "deploy", Position = 0, Input = inputDoc.RootElement }).StepKey;
        var request = new WorkflowCallbackStepRunRequest
        {
            Handle = store.Handle, WorkflowId = "wf-deploy-csharp", StepName = "deploy", StepKey = stepKey,
            Position = 0, Input = inputDoc.RootElement, RequiresApproval = true,
        };

        var pending = await ish.WorkflowCallbackStepRunHandlerAsync(request,
            (input, token) => ValueTask.FromResult<object?>(input.Clone()));

        if (pending.Status == "pending_approval")
        {
            var snapshotId = pending.SnapshotId!;
            Console.WriteLine($"Caught approval gate: Step 'deploy', Snapshot '{snapshotId}'");
            ish.WorkflowApprove(new WorkflowApproveRequest { Handle = store.Handle, SnapshotId = snapshotId });
            Console.WriteLine("Approval successfully recorded in native durability store.");

            var res = await ish.WorkflowCallbackStepRunHandlerAsync(request,
                (input, token) => ValueTask.FromResult<object?>(input.Clone()));
            Console.WriteLine("Step resumed after approval successfully!");
        }
    }
}
