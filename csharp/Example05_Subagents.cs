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
        var prep = ish.SubagentTaskPrepare(new SubagentTaskPrepareRequest
        {
            Prompt = "Analyze Q3 hardware margins",
            SourceData = [new SubagentTaskPrepareRequestSourceDataItem { Key = "macro", Value = "positive" }],
            PassByReference = true,
        });
        Console.WriteLine($"Subagent Prepared Task:\n\"{prep.Prompt[..Math.Min(90, prep.Prompt.Length)]}...\"");
    }
}
