package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.CodeEvaluator;
import io.github.ishharness.IshClient;
import io.github.ishharness.PermissionRule;
import io.github.ishharness.PermissionsCheckRequest;
import io.github.ishharness.PermissionsCreateRequest;
import io.github.ishharness.PermissionsManager;
import io.github.ishharness.Sandbox;
import io.github.ishharness.SandboxCreateRequest;
import io.github.ishharness.SandboxDeleteRequest;
import io.github.ishharness.SandboxEditFileRequest;
import io.github.ishharness.SandboxEvalExpressionRequest;
import io.github.ishharness.SandboxEvalExpressionResponse;
import io.github.ishharness.SandboxGlobRequest;
import io.github.ishharness.SandboxGrepRequest;
import io.github.ishharness.SandboxLsRequest;
import io.github.ishharness.SandboxReadFileRequest;
import io.github.ishharness.SandboxToolsRequest;
import io.github.ishharness.SandboxWriteFileRequest;
import io.github.ishharness.ToolDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Example 07: Sandboxed Virtual Filesystem &amp; Declarative Permissions.
 *
 * <ul>
 *   <li>A bounded Sandbox that prevents path traversal attacks
 *   <li>Built-in filesystem tools: read_file, write_file, edit_file, delete, ls, glob, grep, execute
 *   <li>An agent that drives those tools through a scripted host model
 *   <li>In-process mathematical and data-transformation evaluation (CodeEvaluator)
 *   <li>Declarative permission rules (PermissionsManager; allow/deny policies with glob matching)
 * </ul>
 */
public final class Example07_SandboxedFilesystem {
    private static void run(Path sandboxDir) {
        System.out.println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
        try (IshClient client = IshClient.open(new ClientOptions());
             Sandbox sandbox = Sandbox.create(client, new SandboxCreateRequest().withRootDir(sandboxDir.toString()))) {
            // 1. Create the sandbox and retrieve its tools
            List<ToolDescriptor> fsTools = sandbox.agentTools(new SandboxToolsRequest()).getTools();
            System.out.println("1. Loaded " + fsTools.size() + " filesystem tools: "
                + fsTools.stream().map(item -> item.getName()).collect(Collectors.joining(", ")));

            // 2. Write and Read a file
            System.out.println("2. Writing 'config.json' inside sandbox:");
            var written = sandbox.writeFile(new SandboxWriteFileRequest()
                .withPath("config.json").withContent("{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}"));
            System.out.println("   " + written.getOutput());

            System.out.println("3. Reading 'config.json':");
            System.out.println("   " + sandbox.readFile(new SandboxReadFileRequest().withPath("config.json")).getOutput());

            // 4. Edit file using exact replacement
            System.out.println("4. Editing 'config.json' (changing port to 9090):");
            var edited = sandbox.editFile(new SandboxEditFileRequest()
                .withPath("config.json").withTarget("\"port\": 8080").withReplacement("\"port\": 9090"));
            System.out.println("   " + edited.getOutput());

            // 5. List directory contents
            System.out.println("5. Listing directory:");
            System.out.println("   " + sandbox.list(new SandboxLsRequest().withPath(".")).getOutput());

            // 6. Pattern search with glob and grep
            System.out.println("6. Searching for files with glob and grep:");
            System.out.println("   glob(*.json) -> " + sandbox.glob(new SandboxGlobRequest().withPattern("*.json")).getOutput());
            System.out.println("   grep(9090) -> " + sandbox.grep(new SandboxGrepRequest().withQuery("9090")).getOutput());

            // 7. Path traversal is refused by the sandbox
            System.out.println("7. Path traversal attempt on '../../etc/passwd':");
            try {
                sandbox.readFile(new SandboxReadFileRequest().withPath("../../etc/passwd"));
                System.out.println("   NOT BLOCKED");
            } catch (Exception e) {
                System.out.println("   Blocked: the sandbox refused a path outside its root.");
            }

            // 8. An agent drives the same tools through a scripted host model
            System.out.println("8. Agent using the filesystem tools:");
            AgentRunRequest request = new AgentRunRequest()
                .withAgentName("file_assistant")
                .withSystemPrompt("You manage files inside the sandbox.")
                .withUserPrompt("Save a note and read it back.")
                .withTools(fsTools);
            AgentHandlers handlers = new AgentHandlers().withModel(scripted(
                calls(call("call_1", "write_file", Map.of("path", "notes.txt", "content", "Written by the agent."))),
                calls(call("call_2", "read_file", Map.of("path", "notes.txt"))),
                reply("I saved and re-read notes.txt.")));
            var result = client.agentRun(request, handlers, null);
            System.out.println("   Assistant: " + result.getContent());
            System.out.println("   Tool calls: " + result.getToolCallsCount());
            System.out.println("   notes.txt -> " + sandbox.readFile(new SandboxReadFileRequest().withPath("notes.txt")).getOutput());

            // 9. In-process evaluation
            System.out.println("9. In-process code evaluation with CodeEvaluator:");
            SandboxEvalExpressionResponse evaluated;
            try (CodeEvaluator evaluator = new CodeEvaluator(client)) {
                evaluated = evaluator.evalCode(new SandboxEvalExpressionRequest().withCode("sum([x**2 for x in range(1, 11)])"));
            }
            System.out.println("   eval('sum([x**2 for x in range(1, 11)])') -> " + evaluated.getOutput());

            // 10. Declarative Permission Rules
            System.out.println("10. Testing declarative permission enforcement:");
            try (PermissionsManager permissions = PermissionsManager.create(client, new PermissionsCreateRequest().withRules(List.of(
                new PermissionRule().withPaths(List.of(".env*", "secrets/**")).withOperations(List.of("*")).withMode("deny"),
                new PermissionRule().withPaths(List.of("*.json")).withOperations(List.of("read", "write")).withMode("allow"))))) {
                boolean allowed = permissions.explain(new PermissionsCheckRequest().withOperation("read").withPath("config.json")).getAllowed();
                boolean denied = permissions.explain(new PermissionsCheckRequest().withOperation("read").withPath(".env.secret")).getAllowed();
                System.out.println("   Check read on 'config.json': allowed=" + allowed);
                System.out.println("   Check read on '.env.secret': allowed=" + denied);
            }

            // 11. Delete file
            System.out.println("11. Deleting 'config.json' inside sandbox:");
            System.out.println("   " + sandbox.delete(new SandboxDeleteRequest().withPath("config.json")).getOutput());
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
