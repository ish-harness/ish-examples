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
        using var client = await IshClient.OpenAsync(new ClientOptions());
        var directory = Directory.CreateTempSubdirectory("ish_csharp_workspace_");
        var workspace = (directory.ResolveLinkTarget(true) ?? directory).FullName;
        try
        {
            File.WriteAllText(Path.Combine(workspace, "AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            File.WriteAllText(Path.Combine(workspace, "math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            using var sandbox = await Sandbox.CreateAsync(client, new SandboxCreateRequest { RootDir = workspace });
            Console.WriteLine("1. Workspace AGENTS.md:");
            Console.WriteLine((await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "AGENTS.md" })).Output);
            Console.WriteLine("2. Original math.py:");
            Console.WriteLine((await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "math.py" })).Output);

            Console.WriteLine("3. Agent fixing math.py with the sandbox tools");
            var request = new AgentRunRequest
            {
                AgentName = "cli_coding_agent",
                SystemPrompt = "You are a coding agent. Follow the workspace guidelines and verify every fix.",
                UserPrompt = "Fix the bug in math.py.",
                Tools = (await sandbox.AgentToolsAsync(new SandboxToolsRequest())).Tools,
            };
            var handlers = new AgentHandlers
            {
                Model = Scripted(
                    Calls(Call("call_1", "read_file", new { path = "AGENTS.md" })),
                    Calls(Call("call_2", "edit_file", new { path = "math.py", target = "return a - b", replacement = "return a + b" })),
                    Calls(Call("call_3", "read_file", new { path = "math.py" })),
                    Reply("Fixed add() in math.py and verified the change.")),
            };
            var result = await client.AgentRunAsync(request, handlers);
            Console.WriteLine($"   Assistant: {result.Content}");
            Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");

            Console.WriteLine("4. Patched math.py:");
            Console.WriteLine((await sandbox.ReadFileAsync(new SandboxReadFileRequest { Path = "math.py" })).Output);
            // Release the native directory handle before the workspace is removed.
            sandbox.Close();
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
