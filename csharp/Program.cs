using System;
using System.Collections.Generic;
using System.Threading.Tasks;

namespace Ish.Examples;

class Program
{
    static readonly (string Name, Func<Task> Run)[] Examples =
    [
        ("01_quickstart", Example01_Quickstart.RunAsync),
        ("02_workflows", Example02_Workflows.RunAsync),
        ("03_skills", Example03_Skills.RunAsync),
        ("04_mcp_tools", Example04_McpTools.RunAsync),
        ("05_subagents", Example05_Subagents.RunAsync),
        ("06_memory", Example06_Memory.RunAsync),
        ("07_sandboxed_filesystem", Example07_SandboxedFilesystem.RunAsync),
        ("08_approval_gates", Example08_ApprovalGates.RunAsync),
        ("09_streaming_and_server", Example09_StreamingAndServer.RunAsync),
        ("10_interceptors_and_guardrails", Example10_InterceptorsAndGuardrails.RunAsync),
        ("11_cli_coding_agent", Example11_CliCodingAgent.RunAsync),
        ("12_sessions", Example12_Sessions.RunAsync),
        ("13_container", Example13_Container.RunAsync),
        ("14_postgres_sessions", Example14_PostgresSessions.RunAsync),
    ];

    static async Task<int> Main(string[] args)
    {
        var topic = args.Length > 0 ? args[0].ToLowerInvariant() : "all";
        if (topic == "all")
        {
            foreach (var (name, run) in Examples)
            {
                Console.WriteLine($"\n--- Running {name} ---");
                await run();
            }
            return 0;
        }
        foreach (var (name, run) in Examples)
        {
            if (name == topic || name.StartsWith(topic + "_", StringComparison.Ordinal))
            {
                await run();
                return 0;
            }
        }
        Console.Error.WriteLine($"Unknown topic '{topic}'. Use 01..14 or all.");
        return 1;
    }
}
