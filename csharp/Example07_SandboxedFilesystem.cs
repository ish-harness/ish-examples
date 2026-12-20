using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 07: Sandboxed filesystem and declarative permissions. A <see cref="Sandbox"/> reads, writes, edits, lists, searches
/// and deletes files under its root and refuses paths outside it; an <see cref="Agent"/> with the sandbox as a member drives
/// the same filesystem tools; <see cref="CodeEvaluator"/> evaluates an expression and <see cref="Permissions"/> checks rules.
/// </summary>
public static class Example07_SandboxedFilesystem
{
    // The filesystem tools Rust adds to an agent given a Sandbox (the catalog of the internal sandbox.tools operation).
    private static readonly string[] FsTools = ["read_file", "write_file", "edit_file", "delete", "ls", "glob", "grep", "execute"];

    public static async Task RunAsync()
    {
        var directory = Directory.CreateTempSubdirectory("ish-sandbox-demo-");
        try
        {
            await RunSandbox(directory.FullName);
        }
        finally
        {
            directory.Delete(true);
        }
    }

    private static async Task RunSandbox(string sandboxDir)
    {
        Console.WriteLine("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");

        // 1. Create the sandbox; an agent given it gets the filesystem tools
        using var sandbox = new Sandbox { RootDir = sandboxDir };
        Console.WriteLine($"1. Loaded {FsTools.Length} filesystem tools: {string.Join(", ", FsTools)}");

        // 2. Write and Read a file
        Console.WriteLine("2. Writing 'config.json' inside sandbox:");
        var written = await sandbox.WriteFileAsync("config.json", "{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}");
        Console.WriteLine($"   {written}");

        Console.WriteLine("3. Reading 'config.json':");
        Console.WriteLine($"   {await sandbox.ReadFileAsync("config.json")}");

        // 4. Edit file using exact replacement
        Console.WriteLine("4. Editing 'config.json' (changing port to 9090):");
        var edited = await sandbox.EditFileAsync("config.json", "\"port\": 8080", replacement: "\"port\": 9090");
        Console.WriteLine($"   {edited}");

        // 5. List directory contents
        Console.WriteLine("5. Listing directory:");
        Console.WriteLine($"   {await sandbox.ListAsync(path: ".")}");

        // 6. Pattern search with glob and grep
        Console.WriteLine("6. Searching for files with glob and grep:");
        Console.WriteLine($"   glob(*.json) -> {await sandbox.GlobAsync(pattern: "*.json")}");
        Console.WriteLine($"   grep(9090) -> {await sandbox.GrepAsync("9090")}");

        // 7. Path traversal is refused by the sandbox
        Console.WriteLine("7. Path traversal attempt on '../../etc/passwd':");
        try
        {
            await sandbox.ReadFileAsync("../../etc/passwd");
            Console.WriteLine("   NOT BLOCKED");
        }
        catch (Exception)
        {
            Console.WriteLine("   Blocked: the sandbox refused a path outside its root.");
        }

        // 8. An agent drives the same tools through a scripted host model
        Console.WriteLine("8. Agent using the filesystem tools:");
        var model = Scripted(
            Calls(Call("call_1", "write_file", new { path = "notes.txt", content = "Written by the agent." })),
            Calls(Call("call_2", "read_file", new { path = "notes.txt" })),
            Reply("I saved and re-read notes.txt."));
        var agent = new Agent
        {
            Name = "file_assistant",
            Instructions = "You manage files inside the sandbox.",
            Sandbox = sandbox,
            ModelHandler = (_, _) => model(),
        };
        var result = await agent.RunAsync("Save a note and read it back.");
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        Console.WriteLine($"   notes.txt -> {await sandbox.ReadFileAsync("notes.txt")}");

        // 9. In-process evaluation
        Console.WriteLine("9. In-process code evaluation with CodeEvaluator:");
        var evaluated = await CodeEvaluator.EvalAsync("sum([x**2 for x in range(1, 11)])");
        Console.WriteLine($"   eval('sum([x**2 for x in range(1, 11)])') -> {evaluated}");

        // 10. Declarative Permission Rules
        Console.WriteLine("10. Testing declarative permission enforcement:");
        using var permissions = new Permissions
        {
            Rules =
            [
                new() { Paths = [".env*", "secrets/**"], Operations = ["*"], Mode = "deny" },
                new() { Paths = ["*.json"], Operations = ["read", "write"], Mode = "allow" },
            ],
        };
        var allowed = (await permissions.CheckAsync("config.json", operation: "read")).Allowed == true ? "true" : "false";
        var denied = (await permissions.CheckAsync(".env.secret", operation: "read")).Allowed == true ? "true" : "false";
        Console.WriteLine($"   Check read on 'config.json': allowed={allowed}");
        Console.WriteLine($"   Check read on '.env.secret': allowed={denied}");

        // 11. Delete file
        Console.WriteLine("11. Deleting 'config.json' inside sandbox:");
        Console.WriteLine($"   {await sandbox.DeleteAsync("config.json")}");
    }
}
