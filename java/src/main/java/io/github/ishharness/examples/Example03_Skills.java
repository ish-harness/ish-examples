package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryGetRequest;
import io.github.ishharness.MemoryStore;
import io.github.ishharness.MemoryStoreRequest;
import io.github.ishharness.SkillActivation;
import io.github.ishharness.SkillCatalog;
import io.github.ishharness.SkillsActivateRequest;
import io.github.ishharness.SkillsAddSearchPathRequest;
import io.github.ishharness.SkillsGetRequest;
import io.github.ishharness.SkillsListFilesRequest;
import io.github.ishharness.SkillsReadReferenceRequest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Example03_Skills {
    public static void main(String[] args) {
        System.out.println("=== Example 03: Progressive Skills ===");
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString());
             SkillCatalog registry = new SkillCatalog(ish);
             MemoryStore memory = new MemoryStore(ish)) {
            // 1. Discover skills adhering to agentskills.io from disk
            Path skillsDir = skillsDir();
            registry.addSearchPath(SkillsAddSearchPathRequest.builder().path(skillsDir.toString()).build());
            List<List<String>> loaded = registry.list();
            System.out.println("1. Discovered " + loaded.size() + " skills:");
            for (List<String> entry : loaded) System.out.println("   - " + entry.get(0) + ": " + entry.get(1));

            // 2. Level 1 Progressive Disclosure: Render system prompt catalog
            System.out.println("2. Level 1 catalog prompt:");
            System.out.println(registry.getCatalogPrompt());

            // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
            String reviewDir = skillsDir.resolve("code-review").toString();
            String reviewContent = registry.get(SkillsGetRequest.builder().name("code-review").build());
            System.out.println("3. Level 2 instructions preview for code-review:");
            System.out.println(preview(reviewContent, 160));

            // 4. Level 3 Progressive Disclosure: References & Script Resources
            List<String> refs = registry.listFiles(SkillsListFilesRequest.builder().skillDir(reviewDir).subdir("references").build());
            System.out.println("4. Level 3 references for code-review: " + jsonList(refs));
            String checklist = registry.readReference(SkillsReadReferenceRequest.builder().skillDir(reviewDir).skillName("code-review").relativePath(refs.get(0)).build());
            System.out.println("   " + refs.get(0) + " preview:");
            System.out.println(preview(checklist, 180));
            List<String> scripts = registry.listFiles(SkillsListFilesRequest.builder().skillDir(skillsDir.resolve("data-analyst").toString()).subdir("scripts").build());
            System.out.println("   Level 3 scripts for data-analyst: " + jsonList(scripts));

            // 5. Compose the loaded skill with the shared Agent inputs
            IshClient.Tool runStaticAnalysis = tool("run_static_analysis", "Run AST analysis on source code.",
                "{\"type\":\"object\",\"properties\":{\"file_path\":{\"type\":\"string\"}},\"required\":[\"file_path\"]}",
                arguments -> "Static analysis for " + arguments.get("file_path").asText() + ": 0 warnings, syntax valid.");
            IshClient.HostSubagent secAnalyst = new IshClient.HostSubagent("security_analyst", "Autonomous subagent for deep security analysis.",
                (IshClient.HostSubagentHandler) (task, context, cancellation) -> "Security audit pass: No injection or buffer vulnerabilities detected.");

            // MemoryStore remains a direct Rust-backed API. Attach its Rust-generated
            // prompt and tools explicitly through the common Agent fields.
            memory.store(MemoryStoreRequest.builder().key("review_policy").content("All pull requests must verify security invariants.").build());
            SkillActivation activeReview = registry.activate(SkillsActivateRequest.builder().name("code-review").build());
            List<String> parts = new ArrayList<>();
            for (String part : new String[] {activeReview.content(), memory.getSystemPromptBlock()}) if (!part.isEmpty()) parts.add(part);
            List<IshClient.Tool> tools = new ArrayList<>(List.of(runStaticAnalysis));
            tools.addAll(IshClient.Tool.fromDescriptors(MAPPER.valueToTree(memory.agentTools())));

            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("lead_reviewer")
                .instructions(String.join("\n\n", parts)).build())
                .modelProvider(scripted(
                    calls(
                        call("call_1", "run_static_analysis", Map.of("file_path", "src/main.py")),
                        call("call_2", "task", Map.of("subagent_name", "security_analyst", "prompt", "Audit src/main.py"))),
                    reply("Review complete: static analysis is clean and the security audit found no issues.")))
                .tools(tools)
                .subagents(List.of(secAnalyst)));

            System.out.println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
            JsonNode result = agent.run("Review src/main.py using the code-review skill.");
            System.out.println("   Assistant: " + result.get("content").asText());
            System.out.println("   Tool calls: " + result.get("tool_calls_count").asLong());
            System.out.println("   Memory lookup result: " + memory.get(MemoryGetRequest.builder().key("review_policy").build()));
        }
    }
}
