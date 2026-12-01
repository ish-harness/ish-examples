using System;
using System.Collections.Generic;
using Ish.Harness;

namespace Ish.Examples;

public static class Example05_Subagents
{
    public static void Run()
    {
        Console.WriteLine("=== [05] ISH C# Subagents & Context Scoping ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var support = new SubagentSupport(ish);

        var sourceData = new[] { new KeyValuePair<string, string>("macro", "positive") };
        var prep = support.PrepareTask("Analyze Q3 hardware margins", sourceData, true);
        Console.WriteLine($"Subagent Prepared Task:\n\"{prep.Prompt[..Math.Min(90, prep.Prompt.Length)]}...\"");
    }
}
