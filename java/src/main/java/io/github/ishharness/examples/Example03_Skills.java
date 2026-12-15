package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.HostSubagent;
import io.github.ishharness.HostSubagentDescriptor;
import io.github.ishharness.HostTool;
import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryAgentToolsRequest;
import io.github.ishharness.MemoryCreateRequest;
import io.github.ishharness.MemoryGetRequest;
import io.github.ishharness.MemoryPromptRequest;
import io.github.ishharness.MemoryStore;
import io.github.ishharness.MemoryStoreRequest;
import io.github.ishharness.SkillCatalog;
import io.github.ishharness.SkillsActivateRequest;
import io.github.ishharness.SkillsAddSearchPathRequest;
import io.github.ishharness.SkillsCreateRequest;
import io.github.ishharness.SkillsGetRequest;
import io.github.ishharness.SkillsListFilesRequest;
import io.github.ishharness.SkillsListRequest;
import io.github.ishharness.SkillsPromptRequest;
import io.github.ishharness.SkillsReadReferenceRequest;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Example 03: Progressive Disclosure Skills (agentskills.io Specification).
 *
 * <ul>
 *   <li>Discovery of skills in the agentskills.io format
 *   <li>Level 1: System prompt catalog with name and description
 *   <li>Level 2: On-demand instruction inspection through Rust SkillCatalog operations
 *   <li>Level 3: Reference files and script resources listed by the Rust catalog
 *   <li>Composing the loaded instructions with a host tool, a host subagent and scoped memory on an
 *       agent that runs offline against a scripted host model
 * </ul>
 */
public final class Example03_Skills {
    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 03: Progressive Skills ===");
        try (IshClient client = IshClient.open(new ClientOptions())) {
            // 1. Discover skills adhering to agentskills.io from disk
            Path skillsDir = skillsDir();
            try (SkillCatalog registry = SkillCatalog.create(client, new SkillsCreateRequest())) {
                registry.addSearchPath(new SkillsAddSearchPathRequest().withPath(skillsDir.toString()));

                List<List<String>> loaded = registry.list(new SkillsListRequest()).skills();
                System.out.println("1. Discovered " + loaded.size() + " skills:");
                for (List<String> skill : loaded) {
                    System.out.println("   - " + skill.get(0) + ": " + skill.get(1));
                }

                // 2. Level 1 Progressive Disclosure: Render system prompt catalog
                System.out.println("2. Level 1 catalog prompt:");
                System.out.println(registry.getCatalogPrompt(new SkillsPromptRequest()).prompt());

                // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
                String reviewDir = skillsDir.resolve("code-review").toString();
                String reviewContent = registry.get(new SkillsGetRequest().withName("code-review")).content().orElse("");
                System.out.println("3. Level 2 instructions preview for code-review:");
                System.out.println(preview(reviewContent, 160));

                // 4. Level 3 Progressive Disclosure: References & Script Resources
                List<String> refs = registry.listFiles(new SkillsListFilesRequest().withSkillDir(reviewDir).withSubdir("references")).files();
                System.out.println("4. Level 3 references for code-review: " + node(refs));
                String checklist = registry.readReference(new SkillsReadReferenceRequest()
                    .withSkillDir(reviewDir).withSkillName("code-review").withRelativePath(refs.get(0))).content();
                System.out.println("   " + refs.get(0) + " preview:");
                System.out.println(preview(checklist, 180));
                List<String> scripts = registry.listFiles(new SkillsListFilesRequest()
                    .withSkillDir(skillsDir.resolve("data-analyst").toString()).withSubdir("scripts")).files();
                System.out.println("   Level 3 scripts for data-analyst: " + node(scripts));

                // 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
                HostTool staticAnalysis = new HostTool(
                    new ToolDescriptor()
                        .withName("run_static_analysis")
                        .withDescription("Run AST analysis on source code.")
                        .withParameters(object("""
                            {"type": "object", "properties": {"file_path": {"type": "string"}}, "required": ["file_path"]}""")),
                    ToolHandler.blocking((name, arguments, cancel) ->
                        text("Static analysis for " + arguments.get("file_path").asText() + ": 0 warnings, syntax valid.")));
                HostSubagent secAnalyst = new HostSubagent(
                    new HostSubagentDescriptor()
                        .withName("security_analyst")
                        .withDescription("Autonomous subagent for deep security analysis."),
                    ToolHandler.blocking((name, arguments, cancel) ->
                        text("Security audit pass: No injection or buffer vulnerabilities detected.")));

                // MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
                try (MemoryStore memory = MemoryStore.create(client, new MemoryCreateRequest())) {
                    memory.store(new MemoryStoreRequest()
                        .withKey("review_policy").withContent("All pull requests must verify security invariants."));
                    var activeReview = registry.activate(new SkillsActivateRequest().withName("code-review"));
                    String memoryPrompt = memory.getSystemPromptBlock(new MemoryPromptRequest()).promptBlock();
                    String instructions = joinParts(activeReview.content(), memoryPrompt);
                    List<ToolDescriptor> memoryTools = memory.agentTools(new MemoryAgentToolsRequest()).tools().stream()
                        .map(Helpers::descriptor).toList();

                    var model = scripted(
                        calls(call("run_static_analysis", Map.of("file_path", "src/main.py")),
                            call("task", Map.of("subagent_name", "security_analyst", "prompt", "Audit src/main.py"))),
                        reply("Review complete: static analysis is clean and the security audit found no issues."));

                    AgentRunRequest request = new AgentRunRequest()
                        .withAgentName("lead_reviewer")
                        .withSystemPrompt(instructions)
                        .withUserPrompt("Review src/main.py using the code-review skill.")
                        .withTools(memoryTools);
                    AgentHandlers handlers = new AgentHandlers()
                        .withTools(List.of(staticAnalysis))
                        .withHostSubagents(List.of(secAnalyst))
                        .withModel(model);

                    System.out.println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
                    var result = client.agentRun(request, handlers, null);
                    System.out.println("   Assistant: " + result.content());
                    System.out.println("   Tool calls: " + result.toolCallsCount());
                    String recalled = memory.get(new MemoryGetRequest().withKey("review_policy")).value().orElse("");
                    System.out.println("   Memory lookup result: " + recalled);
                }
            }
        }
    }
}
