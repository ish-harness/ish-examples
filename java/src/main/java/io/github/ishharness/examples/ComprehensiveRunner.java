package io.github.ishharness.examples;

import java.util.Locale;

public final class ComprehensiveRunner {
    public static void main(String[] args) throws Exception {
        String topic = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "all";
        String[] exampleArgs = new String[0];

        System.out.println("==================================================================");
        System.out.println("ISH Java SDK Examples Runner (Panama FFM / JDK 25+) (Topic: " + topic + ")");
        System.out.println("==================================================================");

        switch (topic) {
            case "01":
            case "01_quickstart":
            case "quickstart":
                Example01_Quickstart.main(exampleArgs);
                break;
            case "02":
            case "02_workflows":
            case "workflows":
                Example02_Workflows.main(exampleArgs);
                break;
            case "03":
            case "03_skills":
            case "skills":
                Example03_Skills.main(exampleArgs);
                break;
            case "04":
            case "04_mcp":
            case "04_mcp_tools":
            case "mcp":
                Example04_McpTools.main(exampleArgs);
                break;
            case "05":
            case "05_subagents":
            case "subagents":
                Example05_Subagents.main(exampleArgs);
                break;
            case "06":
            case "06_memory":
            case "memory":
                Example06_Memory.main(exampleArgs);
                break;
            case "07":
            case "07_sandbox":
            case "07_sandboxed_filesystem":
            case "sandbox":
                Example07_SandboxedFilesystem.main(exampleArgs);
                break;
            case "08":
            case "08_approval":
            case "08_approval_gates":
            case "approval":
                Example08_ApprovalGates.main(exampleArgs);
                break;
            case "09":
            case "09_server":
            case "09_streaming_and_server":
            case "server":
                Example09_StreamingAndServer.main(exampleArgs);
                break;
            case "10":
            case "10_guardrails":
            case "10_interceptors_and_guardrails":
            case "guardrails":
                Example10_InterceptorsAndGuardrails.main(exampleArgs);
                break;
            case "11":
            case "11_coding":
            case "11_cli_coding_agent":
            case "coding":
                Example11_CliCodingAgent.main(exampleArgs);
                break;
            case "12":
            case "12_sessions":
                Example12_Sessions.main(exampleArgs);
                break;
            case "13":
            case "13_container":
                Example13_Container.main(exampleArgs);
                break;
            case "14":
            case "14_postgres_sessions":
                Example14_PostgresSessions.main(exampleArgs);
                break;
            case "all":
            default:
                Example01_Quickstart.main(exampleArgs);
                System.out.println();
                Example02_Workflows.main(exampleArgs);
                System.out.println();
                Example03_Skills.main(exampleArgs);
                System.out.println();
                Example04_McpTools.main(exampleArgs);
                System.out.println();
                Example05_Subagents.main(exampleArgs);
                System.out.println();
                Example06_Memory.main(exampleArgs);
                System.out.println();
                Example07_SandboxedFilesystem.main(exampleArgs);
                System.out.println();
                Example08_ApprovalGates.main(exampleArgs);
                System.out.println();
                Example09_StreamingAndServer.main(exampleArgs);
                System.out.println();
                Example10_InterceptorsAndGuardrails.main(exampleArgs);
                System.out.println();
                Example11_CliCodingAgent.main(exampleArgs);
                Example12_Sessions.main(exampleArgs);
                Example13_Container.main(exampleArgs);
                Example14_PostgresSessions.main(exampleArgs);
                break;
        }

        System.out.println("\nExecution finished successfully!");
    }
}
