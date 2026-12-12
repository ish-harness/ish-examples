using System;
using System.IO;
using Ish.Harness;

namespace Ish.Examples;

public static class Example07_SandboxedFilesystem
{
    public static void Run()
    {
        Console.WriteLine("=== [07] ISH C# Sandboxed Virtual Filesystem ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var tempDir = Path.Combine(Path.GetTempPath(), $"ish-csharp-sandbox-{Guid.NewGuid():N}");
        Directory.CreateDirectory(tempDir);
        try
        {
            using var sandbox = new Sandbox(ish, new SandboxCreateRequest { RootDir = tempDir });
            sandbox.WriteFile(new SandboxWriteFileRequest { Path = "appsettings.json", Content = "{\"Logging\": {\"LogLevel\": {\"Default\": \"Information\"}}}" });
            var content = sandbox.ReadFile(new SandboxReadFileRequest { Path = "appsettings.json" });
            Console.WriteLine($"Sandbox written & read: {content.Trim()}");

            try
            {
                sandbox.ReadFile(new SandboxReadFileRequest { Path = "../../etc/passwd" });
                Console.WriteLine("WARNING: Traversal allowed!");
            }
            catch (Exception ex)
            {
                Console.WriteLine($"Path traversal safely blocked: {ex.Message[..Math.Min(60, ex.Message.Length)]}...");
            }
        }
        finally
        {
            Directory.Delete(tempDir, true);
        }
    }
}
