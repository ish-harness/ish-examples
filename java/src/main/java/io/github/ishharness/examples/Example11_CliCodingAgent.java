package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.Functions;
import io.github.ishharness.IshClient;
import io.github.ishharness.LocalSandbox;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class Example11_CliCodingAgent {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 11: Sandboxed Workspace Editing ===");
        Path workspace = Files.createTempDirectory("ish_java_workspace_").toRealPath();
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            Files.writeString(workspace.resolve("AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            Files.writeString(workspace.resolve("math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            try (LocalSandbox sandbox = new LocalSandbox(workspace.toString(), null, null, null, null, null, null, null, null)) {
                System.out.println("1. Workspace AGENTS.md:");
                System.out.println(sandbox.readFile("AGENTS.md"));
                System.out.println("2. Original math.py:");
                System.out.println(sandbox.readFile("math.py"));

                System.out.println("3. Agent fixing math.py with the sandbox tools");
                List<IshClient.Tool> fsTools = IshClient.Tool.fromDescriptors(MAPPER.valueToTree(Functions.filesystemTools(sandbox).tools()));
                Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("cli_coding_agent")
                    .instructions("You are a coding agent. Follow the workspace guidelines and verify every fix.").build())
                    .modelProvider(scripted(
                        calls(call("call_1", "read_file", Map.of("path", "AGENTS.md"))),
                        calls(call("call_2", "edit_file", Map.of("path", "math.py", "target", "return a - b", "replacement", "return a + b"))),
                        calls(call("call_3", "read_file", Map.of("path", "math.py"))),
                        reply("Fixed add() in math.py and verified the change.")))
                    .tools(fsTools));
                JsonNode result = agent.runAsync("Fix the bug in math.py.").get();
                System.out.println("   Assistant: " + result.get("content").asText());
                System.out.println("   Tool calls: " + result.get("tool_calls_count").asLong());

                System.out.println("4. Patched math.py:");
                System.out.println(sandbox.readFile("math.py"));
            }
        } finally {
            try (var walk = Files.walk(workspace)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
