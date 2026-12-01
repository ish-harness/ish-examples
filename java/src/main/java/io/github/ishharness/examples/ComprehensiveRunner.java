package io.github.ishharness.examples;

public final class ComprehensiveRunner {
    public static void main(String[] args) throws Exception {
        String topic = args.length > 0 ? args[0].toLowerCase() : "all";

        System.out.println("==================================================================");
        System.out.println("ISH Java SDK Examples Runner (Panama FFM / JDK 25+) (Topic: " + topic + ")");
        System.out.println("==================================================================");

        switch (topic) {
            case "01":
            case "01_quickstart":
            case "quickstart":
                Example01_Quickstart.main(args);
                break;
            case "02":
            case "02_workflows":
            case "workflows":
                Example02_Workflows.main(args);
                break;
            case "03":
            case "03_skills":
            case "skills":
                Example03_Skills.main(args);
                break;
            case "04":
            case "04_mcp":
            case "04_mcp_tools":
            case "mcp":
                Example04_McpTools.main(args);
                break;
            case "05":
            case "05_subagents":
            case "subagents":
                Example05_Subagents.main(args);
                break;
            case "06":
            case "06_memory":
            case "memory":
                Example06_Memory.main(args);
                break;
            case "07":
            case "07_sandbox":
            case "07_sandboxed_filesystem":
            case "sandbox":
                Example07_SandboxedFilesystem.main(args);
                break;
            case "08":
            case "08_approval":
            case "08_approval_gates":
            case "approval":
                Example08_ApprovalGates.main(args);
                break;
            case "09":
            case "09_server":
            case "09_streaming_and_server":
            case "server":
                Example09_StreamingAndServer.main(args);
                break;
            case "10":
            case "10_guardrails":
            case "10_interceptors_and_guardrails":
            case "guardrails":
                Example10_InterceptorsAndGuardrails.main(args);
                break;
            case "11":
            case "11_coding":
            case "11_cli_coding_agent":
            case "coding":
                Example11_CliCodingAgent.main(args);
                break;
            case "all":
            default:
                Example01_Quickstart.main(args);
                System.out.println();
                Example02_Workflows.main(args);
                System.out.println();
                Example03_Skills.main(args);
                System.out.println();
                Example04_McpTools.main(args);
                System.out.println();
                Example05_Subagents.main(args);
                System.out.println();
                Example06_Memory.main(args);
                System.out.println();
                Example07_SandboxedFilesystem.main(args);
                System.out.println();
                Example08_ApprovalGates.main(args);
                System.out.println();
                Example09_StreamingAndServer.main(args);
                System.out.println();
                Example10_InterceptorsAndGuardrails.main(args);
                System.out.println();
                Example11_CliCodingAgent.main(args);
                break;
        }

        System.out.println("\nExecution finished successfully!");
    }
}
