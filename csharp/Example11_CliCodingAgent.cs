using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 11: Sandboxed workspace editing. A coding <see cref="Agent"/> with a <see cref="Sandbox"/> member reads the
/// workspace guidelines, fixes a bug in math.py with the sandbox tools and verifies it, driven by a scripted host model.
/// </summary>
public static class Example11_CliCodingAgent
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 11: Sandboxed Workspace Editing ===");
        var directory = Directory.CreateTempSubdirectory("ish_csharp_workspace_");
        var workspace = (directory.ResolveLinkTarget(true) ?? directory).FullName;
        try
        {
            File.WriteAllText(Path.Combine(workspace, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            File.WriteAllText(Path.Combine(workspace, "math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            using var sandbox = new Sandbox { RootDir = workspace };
            Console.WriteLine("1. Workspace AGENTS.md:");
            Console.WriteLine(await sandbox.ReadFileAsync("AGENTS.md"));
            Console.WriteLine("2. Original math.py:");
            Console.WriteLine(await sandbox.ReadFileAsync("math.py"));

            Console.WriteLine("3. Agent fixing math.py with the sandbox tools");
            var model = Scripted(
                Calls(Call("call_1", "read_file", new { path = "AGENTS.md" })),
                Calls(Call("call_2", "edit_file", new { path = "math.py", target = "return a - b", replacement = "return a + b" })),
                Calls(Call("call_3", "read_file", new { path = "math.py" })),
                Reply("Fixed add() in math.py and verified the change."));
            var agent = new Agent
            {
                Name = "cli_coding_agent",
                Instructions = "You are a coding agent. Follow the workspace guidelines and verify every fix.",
                Sandbox = sandbox,
                ModelHandler = (_, _) => model(),
            };
            var result = await agent.RunAsync("Fix the bug in math.py.");
            Console.WriteLine($"   Assistant: {result.Content}");
            Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");

            Console.WriteLine("4. Patched math.py:");
            Console.WriteLine(await sandbox.ReadFileAsync("math.py"));
            // Release the native directory handle before the workspace is removed.
            sandbox.Close();
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
