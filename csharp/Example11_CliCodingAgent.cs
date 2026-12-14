using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example11_CliCodingAgent
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 11: Sandboxed Workspace Editing ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var directory = Directory.CreateTempSubdirectory("ish_csharp_workspace_");
        var workspace = (directory.ResolveLinkTarget(true) ?? directory).FullName;
        try
        {
            File.WriteAllText(Path.Combine(workspace, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            File.WriteAllText(Path.Combine(workspace, "math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            using var sandbox = new LocalSandbox(workspace);
            Console.WriteLine("1. Workspace AGENTS.md:");
            Console.WriteLine(sandbox.ReadFile("AGENTS.md"));
            Console.WriteLine("2. Original math.py:");
            Console.WriteLine(sandbox.ReadFile("math.py"));

            Console.WriteLine("3. Agent fixing math.py with the sandbox tools");
            var agent = new Agent(ish, new AgentRequest
            {
                AgentName = "cli_coding_agent",
                ModelProvider = Scripted(
                    Calls(Call("call_1", "read_file", new { path = "AGENTS.md" })),
                    Calls(Call("call_2", "edit_file", new { path = "math.py", target = "return a - b", replacement = "return a + b" })),
                    Calls(Call("call_3", "read_file", new { path = "math.py" })),
                    Reply("Fixed add() in math.py and verified the change.")),
                Instructions = "You are a coding agent. Follow the workspace guidelines and verify every fix.",
                Tools = [.. Tool.FromDescriptors(Functions.FilesystemTools(sandbox).Tools)],
            });
            var result = await agent.RunAsync("Fix the bug in math.py.");
            Console.WriteLine($"   Assistant: {result.GetProperty("content").GetString()}");
            Console.WriteLine($"   Tool calls: {result.GetProperty("tool_calls_count").GetInt64()}");

            Console.WriteLine("4. Patched math.py:");
            Console.WriteLine(sandbox.ReadFile("math.py"));
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
