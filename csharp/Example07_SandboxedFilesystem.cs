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
        Console.WriteLine("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var directory = Directory.CreateTempSubdirectory("ish-sandbox-demo-");
        var root = (directory.ResolveLinkTarget(true) ?? directory).FullName;
        try
        {
            using var sandbox = new LocalSandbox(root);

            // 1. Instantiate the sandbox and retrieve its 8 tools
            var fsTools = Tool.FromDescriptors(Functions.FilesystemTools(sandbox).Tools);
            Console.WriteLine($"1. Loaded {fsTools.Count} filesystem tools: {string.Join(", ", fsTools.Select(item => item.Name))}");

            // 2. Write and Read a file
            Console.WriteLine("2. Writing 'config.json' inside sandbox:");
            Console.WriteLine($"   {sandbox.WriteFile("config.json", "{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}")}");

            Console.WriteLine("3. Reading 'config.json':");
            Console.WriteLine($"   {sandbox.ReadFile("config.json")}");

            // 4. Edit file using exact replacement
            Console.WriteLine("4. Editing 'config.json' (changing port to 9090):");
            Console.WriteLine($"   {sandbox.EditFile("config.json", "\"port\": 8080", "\"port\": 9090")}");

            // 5. List directory contents
            Console.WriteLine("5. Listing directory:");
            Console.WriteLine($"   {sandbox.Ls(".")}");

            // 6. Pattern search with glob and grep
            Console.WriteLine("6. Searching for files with glob and grep:");
            Console.WriteLine($"   glob(*.json) -> {sandbox.Glob("*.json")}");
            Console.WriteLine($"   grep(9090) -> {sandbox.Grep("9090")}");

            // 7. Path traversal is refused by the sandbox
            Console.WriteLine("7. Path traversal attempt on '../../etc/passwd':");
            try
            {
                sandbox.ReadFile("../../etc/passwd");
                Console.WriteLine("   NOT BLOCKED");
            }
            catch (Exception)
            {
                Console.WriteLine("   Blocked: the sandbox refused a path outside its root.");
            }

            // 8. An agent drives the same tools through a scripted host model
            Console.WriteLine("8. Agent using the filesystem tools:");
            var agent = new Agent(ish, new AgentRequest
            {
                AgentName = "file_assistant",
                ModelProvider = Scripted(
                    Calls(Call("call_1", "write_file", new { path = "notes.txt", content = "Written by the agent." })),
                    Calls(Call("call_2", "read_file", new { path = "notes.txt" })),
                    Reply("I saved and re-read notes.txt.")),
                Instructions = "You manage files inside the sandbox.",
                Tools = [.. fsTools],
            });
            var result = await agent.RunAsync("Save a note and read it back.");
            Console.WriteLine($"   Assistant: {result.GetProperty("content").GetString()}");
            Console.WriteLine($"   Tool calls: {result.GetProperty("tool_calls_count").GetInt64()}");
            Console.WriteLine($"   notes.txt -> {sandbox.ReadFile("notes.txt")}");

            // 9. In-process Python evaluation
            Console.WriteLine("9. In-process code evaluation with CodeEvaluator:");
            var expression = "sum([x**2 for x in range(1, 11)])";
            Console.WriteLine($"   eval_code('{expression}') -> {new CodeEvaluator(ish).EvalCode(new SandboxEvalExpressionRequest { Code = expression })}");

            // 10. Declarative Permission Rules
            Console.WriteLine("10. Testing declarative permission enforcement:");
            using var permissions = new PermissionsManager(ish, new PermissionsCreateRequest
            {
                Rules =
                [
                    new PermissionRule { Paths = [".env*", "secrets/**"], Operations = ["*"], Mode = "deny" },
                    new PermissionRule { Paths = ["*.json"], Operations = ["read", "write"], Mode = "allow" },
                ],
            });
            foreach (var path in new[] { "config.json", ".env.secret" })
            {
                var allowed = permissions.Check(new PermissionsCheckRequest { Operation = "read", Path = path }).ToString().ToLowerInvariant();
                Console.WriteLine($"   Check read on '{path}': allowed={allowed}");
            }

            // 11. Delete file
            Console.WriteLine("11. Deleting 'config.json' inside sandbox:");
            Console.WriteLine($"   {sandbox.Delete("config.json")}");
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
