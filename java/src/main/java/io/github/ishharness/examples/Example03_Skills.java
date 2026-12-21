package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Example 03: Progressive Disclosure Skills (agentskills.io Specification).
 *
 * <ul>
 *   <li>Discovery of skills in the agentskills.io format
 *   <li>Level 1: System prompt catalog with name and description
 *   <li>Level 2: On-demand instruction inspection through Rust Skills operations
 *   <li>Level 3: Reference files and script resources listed by the Rust catalog
 *   <li>Composing the loaded instructions with a tool, a subagent and scoped memory (a member of the
 *       agent) on an agent that runs offline against a scripted host model
 * </ul>
 */
public final class Example03_Skills {
    static Object runStaticAnalysis(ObjectNode arguments, Cancellation cancellation) {
        return "Static analysis for " + arguments.get("file_path").asText() + ": 0 warnings, syntax valid.";
    }

    static Object securityAnalyst(ObjectNode arguments, Cancellation cancellation) {
        return "Security audit pass: No injection or buffer vulnerabilities detected.";
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 03: Progressive Skills ===");
        // 1. Discover skills adhering to agentskills.io from disk
        Path skillsDir = skillsDir();
        try (Skills registry = new Skills()) {
            registry.addSearchPath(skillsDir.toString());

            List<List<String>> loaded = registry.list().getSkills();
            System.out.println("1. Discovered " + loaded.size() + " skills:");
            for (List<String> skill : loaded) {
                System.out.println("   - " + skill.get(0) + ": " + skill.get(1));
            }

            // 2. Level 1 Progressive Disclosure: Render system prompt catalog
            System.out.println("2. Level 1 catalog prompt:");
            System.out.println(registry.promptText());

            // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
            String reviewDir = skillsDir.resolve("code-review").toString();
            String reviewContent = registry.get("code-review").getContent();
            System.out.println("3. Level 2 instructions preview for code-review:");
            System.out.println(preview(reviewContent, 160));

            // 4. Level 3 Progressive Disclosure: References & Script Resources
            List<String> refs = registry.files(reviewDir, new SkillsListFilesRequest().withSubdir("references"));
            System.out.println("4. Level 3 references for code-review: " + node(refs));
            String checklist = registry.readReference(reviewDir, "code-review", refs.get(0));
            System.out.println("   " + refs.get(0) + " preview:");
            System.out.println(preview(checklist, 180));
            List<String> scripts = registry.files(skillsDir.resolve("data-analyst").toString(),
                new SkillsListFilesRequest().withSubdir("scripts"));
            System.out.println("   Level 3 scripts for data-analyst: " + node(scripts));

            // 5. Compose the loaded skill with a tool, a subagent and scoped memory
            var staticAnalysis = new Tool("run_static_analysis", "Run AST analysis on source code.", "file_path: string",
                Example03_Skills::runStaticAnalysis);
            var secAnalyst = new Subagent("security_analyst", "Autonomous subagent for deep security analysis.",
                Example03_Skills::securityAnalyst);

            // Memory is a Rust-backed object: as a member of the agent, Rust adds its prompt block and tools.
            try (Memory memory = new Memory(new MemoryOptions())) {
                memory.store("review_policy", "All pull requests must verify security invariants.");
                var activeReview = registry.activate("code-review");

                var model = scripted(
                    calls(call("call_1", "run_static_analysis", Map.of("file_path", "src/main.py")),
                        call("call_2", "task", Map.of("subagent_name", "security_analyst", "prompt", "Audit src/main.py"))),
                    reply("Review complete: static analysis is clean and the security audit found no issues."));

                var agent = new Agent()
                    .withName("lead_reviewer")
                    .withInstructions(activeReview.getContent())
                    .withTools(List.of(staticAnalysis))
                    .withSubagents(List.of(secAnalyst))
                    .withMemory(memory)
                    .withModelHandler(model::answer);

                System.out.println("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
                var result = agent.run("Review src/main.py using the code-review skill.");
                System.out.println("   Assistant: " + result.getContent());
                System.out.println("   Tool calls: " + result.getToolCallsCount());
                String recalled = memory.get("review_policy");
                System.out.println("   Memory lookup result: " + recalled);
            }
        }
    }
}
