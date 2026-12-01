using System;
using System.IO;
using Ish.Harness;

namespace Ish.Examples;

public static class Example11_CliCodingAgent
{
    public static void Run()
    {
        Console.WriteLine("=== [11] ISH C# Sandboxed Workspace Editing ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var tempDir = Path.Combine(Path.GetTempPath(), $"ish-csharp-code-{Guid.NewGuid():N}");
        Directory.CreateDirectory(tempDir);
        try
        {
            File.WriteAllText(Path.Combine(tempDir, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            File.WriteAllText(Path.Combine(tempDir, "Math.cs"), "public class Math { public static int Add(int a, int b) => a - b; }\n");

            using var sandbox = new Sandbox(ish, tempDir);
            Console.WriteLine("Workspace AGENTS.md:\n" + sandbox.ReadFile("AGENTS.md").Trim());
            Console.WriteLine("Original code:\n" + sandbox.ReadFile("Math.cs").Trim());
            sandbox.EditFile("Math.cs", "a - b", "a + b");
            Console.WriteLine("Patched code:\n" + sandbox.ReadFile("Math.cs").Trim());
        }
        finally
        {
            Directory.Delete(tempDir, true);
        }
    }
}
