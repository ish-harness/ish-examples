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

            using var sandbox = new Sandbox(ish, new SandboxCreateRequest { RootDir = tempDir });
            Console.WriteLine("Workspace AGENTS.md:\n" + sandbox.ReadFile(new SandboxReadFileRequest { Path = "AGENTS.md" }).Trim());
            Console.WriteLine("Original code:\n" + sandbox.ReadFile(new SandboxReadFileRequest { Path = "Math.cs" }).Trim());
            sandbox.EditFile(new SandboxEditFileRequest { Path = "Math.cs", Target = "a - b", Replacement = "a + b" });
            Console.WriteLine("Patched code:\n" + sandbox.ReadFile(new SandboxReadFileRequest { Path = "Math.cs" }).Trim());
        }
        finally
        {
            Directory.Delete(tempDir, true);
        }
    }
}
