using System;
using System.Threading.Tasks;

namespace Ish.Examples;

class Program
{
    static async Task Main(string[] args)
    {
        string topic = args.Length > 0 ? args[0].ToLowerInvariant() : "all";

        Console.WriteLine("==================================================================");
        Console.WriteLine($"ISH C# / .NET SDK Examples Runner (Topic: {topic})");
        Console.WriteLine("==================================================================");

        switch (topic)
        {
            case "01":
            case "01_quickstart":
            case "quickstart":
                await Example01_Quickstart.RunAsync();
                break;

            case "02":
            case "02_workflows":
            case "workflows":
                Example02_Workflows.Run();
                break;

            case "03":
            case "03_skills":
            case "skills":
                Example03_Skills.Run();
                break;

            case "04":
            case "04_mcp":
            case "04_mcp_tools":
            case "mcp":
                Example04_McpTools.Run();
                break;

            case "05":
            case "05_subagents":
            case "subagents":
                Example05_Subagents.Run();
                break;

            case "06":
            case "06_memory":
            case "memory":
                Example06_Memory.Run();
                break;

            case "07":
            case "07_sandbox":
            case "07_sandboxed_filesystem":
            case "sandbox":
                Example07_SandboxedFilesystem.Run();
                break;

            case "08":
            case "08_approval":
            case "08_approval_gates":
            case "approval":
                await Example08_ApprovalGates.RunAsync();
                break;

            case "09":
            case "09_server":
            case "09_streaming_and_server":
            case "server":
                Example09_StreamingAndServer.Run();
                break;

            case "10":
            case "10_guardrails":
            case "10_interceptors_and_guardrails":
            case "guardrails":
                Example10_InterceptorsAndGuardrails.Run();
                break;

            case "11":
            case "11_coding":
            case "11_cli_coding_agent":
            case "coding":
                Example11_CliCodingAgent.Run();
                break;

            case "all":
            default:
                await Example01_Quickstart.RunAsync();
                Console.WriteLine();
                Example02_Workflows.Run();
                Console.WriteLine();
                Example03_Skills.Run();
                Console.WriteLine();
                Example04_McpTools.Run();
                Console.WriteLine();
                Example05_Subagents.Run();
                Console.WriteLine();
                Example06_Memory.Run();
                Console.WriteLine();
                Example07_SandboxedFilesystem.Run();
                Console.WriteLine();
                await Example08_ApprovalGates.RunAsync();
                Console.WriteLine();
                Example09_StreamingAndServer.Run();
                Console.WriteLine();
                Example10_InterceptorsAndGuardrails.Run();
                Console.WriteLine();
                Example11_CliCodingAgent.Run();
                break;
        }

        Console.WriteLine("\nExecution finished successfully!");
    }
}
