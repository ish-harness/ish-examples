package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Example 07: Sandboxed Virtual Filesystem &amp; Declarative Permissions.
 *
 * <ul>
 *   <li>A bounded Sandbox that prevents path traversal attacks
 *   <li>Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
 *   <li>An agent that has the sandbox as a member (Rust adds those tools) and drives them through a
 *       scripted host model
 *   <li>In-process mathematical and data-transformation evaluation (CodeEvaluator.eval, static)
 *   <li>Declarative permission rules (Permissions; allow/deny policies with glob matching)
 * </ul>
 */
public final class Example07_SandboxedFilesystem {
    /** The tools Rust adds to an agent that has a Sandbox member (agent_tools is internal since 0.2.0). */
    private static final List<String> SANDBOX_TOOL_NAMES =
        List.of("read_file", "write_file", "edit_file", "delete", "ls", "glob", "grep", "execute");

    private static void run(Path sandboxDir) {
        System.out.println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
        try (Sandbox sandbox = new Sandbox(new SandboxOptions().withRootDir(sandboxDir.toString()))) {
            // 1. The sandbox and the tools it gives an agent
            System.out.println("1. Loaded " + SANDBOX_TOOL_NAMES.size() + " filesystem tools: " + String.join(", ", SANDBOX_TOOL_NAMES));

            // 2. Write and Read a file
            System.out.println("2. Writing 'config.json' inside sandbox:");
            String written = sandbox.writeFile("config.json", "{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}");
            System.out.println("   " + written);

            System.out.println("3. Reading 'config.json':");
            System.out.println("   " + sandbox.readFile("config.json"));

            // 4. Edit file using exact replacement
            System.out.println("4. Editing 'config.json' (changing port to 9090):");
            String edited = sandbox.editFile("config.json", "\"port\": 8080",
                new SandboxEditFileRequest().withReplacement("\"port\": 9090"));
            System.out.println("   " + edited);

            // 5. List directory contents
            System.out.println("5. Listing directory:");
            System.out.println("   " + sandbox.list(new SandboxLsRequest().withPath(".")));

            // 6. Pattern search with glob and grep
            System.out.println("6. Searching for files with glob and grep:");
            System.out.println("   glob(*.json) -> " + sandbox.glob(new SandboxGlobRequest().withPattern("*.json")));
            System.out.println("   grep(9090) -> " + sandbox.grep("9090"));

            // 7. Path traversal is refused by the sandbox
            System.out.println("7. Path traversal attempt on '../../etc/passwd':");
            try {
                sandbox.readFile("../../etc/passwd");
                System.out.println("   NOT BLOCKED");
            } catch (Exception e) {
                System.out.println("   Blocked: the sandbox refused a path outside its root.");
            }

            // 8. An agent drives the same tools through a scripted host model
            System.out.println("8. Agent using the filesystem tools:");
            var model = scripted(
                calls(call("call_1", "write_file", Map.of("path", "notes.txt", "content", "Written by the agent."))),
                calls(call("call_2", "read_file", Map.of("path", "notes.txt"))),
                reply("I saved and re-read notes.txt."));
            var agent = new Agent()
                .withName("file_assistant")
                .withInstructions("You manage files inside the sandbox.")
                .withSandbox(sandbox)
                .withModelHandler(model::answer);
            var result = agent.run("Save a note and read it back.");
            System.out.println("   Assistant: " + result.getContent());
            System.out.println("   Tool calls: " + result.getToolCallsCount());
            System.out.println("   notes.txt -> " + sandbox.readFile("notes.txt"));

            // 9. In-process evaluation
            System.out.println("9. In-process code evaluation with CodeEvaluator:");
            String evaluated = CodeEvaluator.eval("sum([x**2 for x in range(1, 11)])");
            System.out.println("   eval('sum([x**2 for x in range(1, 11)])') -> " + evaluated);

            // 10. Declarative Permission Rules
            System.out.println("10. Testing declarative permission enforcement:");
            try (Permissions permissions = new Permissions(new PermissionsOptions().withRules(List.of(
                new PermissionRule().withPaths(List.of(".env*", "secrets/**")).withOperations(List.of("*")).withMode("deny"),
                new PermissionRule().withPaths(List.of("*.json")).withOperations(List.of("read", "write")).withMode("allow"))))) {
                boolean allowed = permissions.check("config.json", new PermissionsCheckRequest().withOperation("read")).getAllowed();
                boolean denied = permissions.check(".env.secret", new PermissionsCheckRequest().withOperation("read")).getAllowed();
                System.out.println("   Check read on 'config.json': allowed=" + allowed);
                System.out.println("   Check read on '.env.secret': allowed=" + denied);
            }

            // 11. Delete file
            System.out.println("11. Deleting 'config.json' inside sandbox:");
            System.out.println("   " + sandbox.delete("config.json"));
        }
    }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("ish-sandbox-demo-").toRealPath();
        try {
            run(directory);
        } finally {
            deleteTree(directory);
        }
    }
}
