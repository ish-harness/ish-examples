package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.IshClient;
import io.github.ishharness.Sandbox;
import io.github.ishharness.SandboxCreateRequest;
import io.github.ishharness.SandboxReadFileRequest;
import io.github.ishharness.SandboxToolsRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Example 11: Sandboxed Workspace Editing.
 *
 * <p>A coding agent reads the workspace guidelines, fixes a bug with the sandbox's edit_file tool and
 * verifies the result, driven by a scripted host model.
 */
public final class Example11_CliCodingAgent {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 11: Sandboxed Workspace Editing ===");
        Path workspace = Files.createTempDirectory("ish_java_workspace_").toRealPath();
        try (IshClient client = IshClient.open(new ClientOptions())) {
            Files.writeString(workspace.resolve("AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            Files.writeString(workspace.resolve("math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            try (Sandbox sandbox = Sandbox.create(client, new SandboxCreateRequest().withRootDir(workspace.toString()))) {
                System.out.println("1. Workspace AGENTS.md:");
                System.out.println(sandbox.readFile(new SandboxReadFileRequest().withPath("AGENTS.md")).getOutput());
                System.out.println("2. Original math.py:");
                System.out.println(sandbox.readFile(new SandboxReadFileRequest().withPath("math.py")).getOutput());

                System.out.println("3. Agent fixing math.py with the sandbox tools");
                AgentRunRequest request = new AgentRunRequest()
                    .withAgentName("cli_coding_agent")
                    .withSystemPrompt("You are a coding agent. Follow the workspace guidelines and verify every fix.")
                    .withUserPrompt("Fix the bug in math.py.")
                    .withTools(sandbox.agentTools(new SandboxToolsRequest()).getTools());
                AgentHandlers handlers = new AgentHandlers().withModel(scripted(
                    calls(call("call_1", "read_file", Map.of("path", "AGENTS.md"))),
                    calls(call("call_2", "edit_file", Map.of("path", "math.py", "target", "return a - b", "replacement", "return a + b"))),
                    calls(call("call_3", "read_file", Map.of("path", "math.py"))),
                    reply("Fixed add() in math.py and verified the change.")));
                var result = client.agentRun(request, handlers, null);
                System.out.println("   Assistant: " + result.getContent());
                System.out.println("   Tool calls: " + result.getToolCallsCount());

                System.out.println("4. Patched math.py:");
                System.out.println(sandbox.readFile(new SandboxReadFileRequest().withPath("math.py")).getOutput());
            }
        } finally {
            deleteTree(workspace);
        }
    }
}
