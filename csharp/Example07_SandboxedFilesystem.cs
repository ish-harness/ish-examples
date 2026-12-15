using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example07_SandboxedFilesystem
{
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
        using var client = await IshClient.OpenAsync(new ClientOptions());

        // 1. Create the sandbox and retrieve its tools
        using var sandbox = await Sandbox.CreateAsync(client, new SandboxCreateRequest { RootDir = sandboxDir });
        var fsTools = (await sandbox.AgentToolsAsync(new SandboxToolsRequest())).Tools ?? [];
        Console.WriteLine($"1. Loaded {fsTools.Count} filesystem tools: {string.Join(", ", fsTools.Select(item => item.Name))}");

        // 2. Write and Read a file
        Console.WriteLine("2. Writing 'config.json' inside sandbox:");
        var written = await sandbox.WriteFileAsync(new SandboxWriteFileRequest { Path = "config.json", Content = "{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}" });
        Console.WriteLine($"   {written.Output}");

        Console.WriteLine("3. Reading 'config.json':");
        Console.WriteLine($"   {(await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "config.json" })).Output}");

        // 4. Edit file using exact replacement
        Console.WriteLine("4. Editing 'config.json' (changing port to 9090):");
        var edited = await sandbox.EditFileAsync(new SandboxEditFileRequest { Path = "config.json", Target = "\"port\": 8080", Replacement = "\"port\": 9090" });
        Console.WriteLine($"   {edited.Output}");

        // 5. List directory contents
        Console.WriteLine("5. Listing directory:");
        Console.WriteLine($"   {(await sandbox.ListAsync(new SandboxLsRequest { Path = "." })).Output}");

        // 6. Pattern search with glob and grep
        Console.WriteLine("6. Searching for files with glob and grep:");
        Console.WriteLine($"   glob(*.json) -> {(await sandbox.GlobAsync(new SandboxGlobRequest { Pattern = "*.json" })).Output}");
        Console.WriteLine($"   grep(9090) -> {(await sandbox.GrepAsync(new SandboxGrepRequest { Query = "9090" })).Output}");

        // 7. Path traversal is refused by the sandbox
        Console.WriteLine("7. Path traversal attempt on '../../etc/passwd':");
        try
        {
            await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "../../etc/passwd" });
            Console.WriteLine("   NOT BLOCKED");
        }
        catch (Exception)
        {
            Console.WriteLine("   Blocked: the sandbox refused a path outside its root.");
        }

        // 8. An agent drives the same tools through a scripted host model
        Console.WriteLine("8. Agent using the filesystem tools:");
        var request = new AgentRunRequest
        {
            AgentName = "file_assistant",
            SystemPrompt = "You manage files inside the sandbox.",
            UserPrompt = "Save a note and read it back.",
            Tools = fsTools,
        };
        var handlers = new AgentHandlers
        {
            Model = Scripted(
                Calls(Call("call_1", "write_file", new { path = "notes.txt", content = "Written by the agent." })),
                Calls(Call("call_2", "read_file", new { path = "notes.txt" })),
                Reply("I saved and re-read notes.txt.")),
        };
        var result = await client.AgentRunAsync(request, handlers);
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        Console.WriteLine($"   notes.txt -> {(await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "notes.txt" })).Output}");

        // 9. In-process evaluation
        Console.WriteLine("9. In-process code evaluation with CodeEvaluator:");
        using var evaluator = new CodeEvaluator(client);
        var evaluated = await evaluator.EvalCodeAsync(new SandboxEvalExpressionRequest { Code = "sum([x**2 for x in range(1, 11)])" });
        Console.WriteLine($"   eval('sum([x**2 for x in range(1, 11)])') -> {evaluated.Output}");

        // 10. Declarative Permission Rules
        Console.WriteLine("10. Testing declarative permission enforcement:");
        using var permissions = await PermissionsManager.CreateAsync(client, new PermissionsCreateRequest
        {
            Rules =
            [
                new PermissionRule { Paths = [".env*", "secrets/**"], Operations = ["*"], Mode = "deny" },
                new PermissionRule { Paths = ["*.json"], Operations = ["read", "write"], Mode = "allow" },
            ],
        });
        var allowed = (await permissions.ExplainAsync(new PermissionsCheckRequest { Operation = "read", Path = "config.json" })).Allowed == true ? "true" : "false";
        var denied = (await permissions.ExplainAsync(new PermissionsCheckRequest { Operation = "read", Path = ".env.secret" })).Allowed == true ? "true" : "false";
        Console.WriteLine($"   Check read on 'config.json': allowed={allowed}");
        Console.WriteLine($"   Check read on '.env.secret': allowed={denied}");

        // 11. Delete file
        Console.WriteLine("11. Deleting 'config.json' inside sandbox:");
        Console.WriteLine($"   {(await sandbox.DeleteAsync(new SandboxDeleteRequest { Path = "config.json" })).Output}");
    }
}
