package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Example 11: Sandboxed Workspace Editing.
 *
 * <p>A coding agent reads the workspace guidelines, fixes a bug with the sandbox's edit_file tool and
 * verifies the result, driven by a scripted host model. The sandbox is a member of the agent, so Rust
 * adds its tools.
 */
public final class Example11_CliCodingAgent {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 11: Sandboxed Workspace Editing ===");
        Path workspace = Files.createTempDirectory("ish_java_workspace_").toRealPath();
        try {
            Files.writeString(workspace.resolve("AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
            Files.writeString(workspace.resolve("math.py"), "def add(a: int, b: int) -> int:\n    return a - b\n");

            try (Sandbox sandbox = new Sandbox(new SandboxOptions().withRootDir(workspace.toString()))) {
                System.out.println("1. Workspace AGENTS.md:");
                System.out.println(sandbox.readFile("AGENTS.md"));
                System.out.println("2. Original math.py:");
                System.out.println(sandbox.readFile("math.py"));

                System.out.println("3. Agent fixing math.py with the sandbox tools");
                var model = scripted(
                    calls(call("call_1", "read_file", Map.of("path", "AGENTS.md"))),
                    calls(call("call_2", "edit_file", Map.of("path", "math.py", "target", "return a - b", "replacement", "return a + b"))),
                    calls(call("call_3", "read_file", Map.of("path", "math.py"))),
                    reply("Fixed add() in math.py and verified the change."));
                var agent = new Agent()
                    .withName("cli_coding_agent")
                    .withInstructions("You are a coding agent. Follow the workspace guidelines and verify every fix.")
                    .withSandbox(sandbox)
                    .withModelHandler(model::answer);
                var result = agent.run("Fix the bug in math.py.");
                System.out.println("   Assistant: " + result.getContent());
                System.out.println("   Tool calls: " + result.getToolCallsCount());

                System.out.println("4. Patched math.py:");
                System.out.println(sandbox.readFile("math.py"));
            }
        } finally {
            deleteTree(workspace);
        }
    }
}
