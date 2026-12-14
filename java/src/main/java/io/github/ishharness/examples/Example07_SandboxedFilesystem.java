package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.CodeEvaluator;
import io.github.ishharness.Functions;
import io.github.ishharness.IshClient;
import io.github.ishharness.LocalSandbox;
import io.github.ishharness.PermissionRule;
import io.github.ishharness.PermissionsCheckRequest;
import io.github.ishharness.PermissionsCreateRequest;
import io.github.ishharness.PermissionsManager;
import io.github.ishharness.SandboxEvalExpressionRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class Example07_SandboxedFilesystem {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 07: Sandboxed Filesystem & Declarative Permissions ===");
        Path directory = Files.createTempDirectory("ish-sandbox-demo-").toRealPath();
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString());
             LocalSandbox sandbox = new LocalSandbox(directory.toString(), null, null, null, null, null, null, null, null)) {
            // 1. Instantiate the sandbox and retrieve its 8 tools
            List<IshClient.Tool> fsTools = IshClient.Tool.fromDescriptors(MAPPER.valueToTree(Functions.filesystemTools(sandbox).tools()));
            System.out.println("1. Loaded " + fsTools.size() + " filesystem tools: "
                + fsTools.stream().map(IshClient.Tool::name).collect(Collectors.joining(", ")));

            // 2. Write and Read a file
            System.out.println("2. Writing 'config.json' inside sandbox:");
            System.out.println("   " + sandbox.writeFile("config.json", "{\"app\": \"ish-harness\", \"port\": 8080, \"debug\": true}"));

            System.out.println("3. Reading 'config.json':");
            System.out.println("   " + sandbox.readFile("config.json"));

            // 4. Edit file using exact replacement
            System.out.println("4. Editing 'config.json' (changing port to 9090):");
            System.out.println("   " + sandbox.editFile("config.json", "\"port\": 8080", "\"port\": 9090"));

            // 5. List directory contents
            System.out.println("5. Listing directory:");
            System.out.println("   " + sandbox.ls("."));

            // 6. Pattern search with glob and grep
            System.out.println("6. Searching for files with glob and grep:");
            System.out.println("   glob(*.json) -> " + sandbox.glob("*.json", null));
            System.out.println("   grep(9090) -> " + sandbox.grep("9090"));

            // 7. Path traversal is refused by the sandbox
            System.out.println("7. Path traversal attempt on '../../etc/passwd':");
            try {
                sandbox.readFile("../../etc/passwd");
                System.out.println("   NOT BLOCKED");
            } catch (Exception blocked) {
                System.out.println("   Blocked: the sandbox refused a path outside its root.");
            }

            // 8. An agent drives the same tools through a scripted host model
            System.out.println("8. Agent using the filesystem tools:");
            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("file_assistant")
                .instructions("You manage files inside the sandbox.").build())
                .modelProvider(scripted(
                    calls(call("call_1", "write_file", Map.of("path", "notes.txt", "content", "Written by the agent."))),
                    calls(call("call_2", "read_file", Map.of("path", "notes.txt"))),
                    reply("I saved and re-read notes.txt.")))
                .tools(fsTools));
            JsonNode result = agent.runAsync("Save a note and read it back.").get();
            System.out.println("   Assistant: " + result.get("content").asText());
            System.out.println("   Tool calls: " + result.get("tool_calls_count").asLong());
            System.out.println("   notes.txt -> " + sandbox.readFile("notes.txt"));

            // 9. In-process Python evaluation
            System.out.println("9. In-process code evaluation with CodeEvaluator:");
            String expression = "sum([x**2 for x in range(1, 11)])";
            System.out.println("   eval_code('" + expression + "') -> "
                + new CodeEvaluator(ish).evalCode(SandboxEvalExpressionRequest.builder().code(expression).build()));

            // 10. Declarative Permission Rules
            System.out.println("10. Testing declarative permission enforcement:");
            try (PermissionsManager permissions = new PermissionsManager(ish, PermissionsCreateRequest.builder().rules(List.of(
                    PermissionRule.builder().paths(List.of(".env*", "secrets/**")).operations(List.of("*")).mode("deny").build(),
                    PermissionRule.builder().paths(List.of("*.json")).operations(List.of("read", "write")).mode("allow").build())).build())) {
                for (String path : new String[] {"config.json", ".env.secret"}) {
                    System.out.println("   Check read on '" + path + "': allowed="
                        + permissions.check(PermissionsCheckRequest.builder().operation("read").path(path).build()));
                }
            }

            // 11. Delete file
            System.out.println("11. Deleting 'config.json' inside sandbox:");
            System.out.println("   " + sandbox.delete("config.json"));
        } finally {
            try (var walk = Files.walk(directory)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
