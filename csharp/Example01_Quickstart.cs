using System;
using System.Threading.Tasks;
using Ish.Harness;

namespace Ish.Examples;

public static class Example01_Quickstart
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== [01] ISH C# Quickstart & Universal Blackboard Context ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        Console.WriteLine($"Connected to ISH Native Core (ABI: {ish.AbiVersion})");

        using var context = new ContextStore(ish);
        context.Set(new ContextSetRequest { Key = "mission_objective", Value = "Analyze quarterly energy consumption patterns" });
        context.Set(new ContextSetRequest { Key = "status_flag", Value = "READY_FOR_EVALUATION" });

        var formattedList = context.ListFormatted();
        Console.WriteLine("\nActive Blackboard Entries:\n" + formattedList);

        var tools = AgentTool.FromDescriptors(context.AgentTools(new ContextAgentToolsRequest { AgentName = "analyst" }));
        Console.WriteLine($"Exported {tools.Count} native progressive context tools for LLM reasoning.");
    }
}
