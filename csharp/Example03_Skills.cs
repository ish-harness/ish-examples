using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example03_Skills
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 03: Progressive Skills ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var registry = new SkillCatalog(ish);
        using var memory = new MemoryStore(ish);

        // 1. Discover skills adhering to agentskills.io from disk
        var skillsDir = SkillsDir();
        registry.AddSearchPath(new SkillsAddSearchPathRequest { Path = skillsDir });
        var loaded = registry.List();
        Console.WriteLine($"1. Discovered {loaded.Count} skills:");
        foreach (var entry in loaded) Console.WriteLine($"   - {entry[0]}: {entry[1]}");

        // 2. Level 1 Progressive Disclosure: Render system prompt catalog
        Console.WriteLine("2. Level 1 catalog prompt:");
        Console.WriteLine(registry.GetCatalogPrompt());

        // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
        var reviewDir = Path.Combine(skillsDir, "code-review");
        var reviewContent = registry.Get(new SkillsGetRequest { Name = "code-review" });
        Console.WriteLine("3. Level 2 instructions preview for code-review:");
        Console.WriteLine(Preview(reviewContent!, 160));

        // 4. Level 3 Progressive Disclosure: References & Script Resources
        var refs = registry.ListFiles(new SkillsListFilesRequest { SkillDir = reviewDir, Subdir = "references" });
        Console.WriteLine($"4. Level 3 references for code-review: {JsonList(refs)}");
        var checklist = registry.ReadReference(new SkillsReadReferenceRequest { SkillDir = reviewDir, SkillName = "code-review", RelativePath = refs[0] });
        Console.WriteLine($"   {refs[0]} preview:");
        Console.WriteLine(Preview(checklist, 180));
        var scripts = registry.ListFiles(new SkillsListFilesRequest { SkillDir = Path.Combine(skillsDir, "data-analyst"), Subdir = "scripts" });
        Console.WriteLine($"   Level 3 scripts for data-analyst: {JsonList(scripts)}");

        // 5. Compose the loaded skill with the shared Agent inputs
        var runStaticAnalysis = MakeTool("run_static_analysis", "Run AST analysis on source code.",
            new { type = "object", properties = new { file_path = new { type = "string" } }, required = new[] { "file_path" } },
            args => $"Static analysis for {args.GetProperty("file_path").GetString()}: 0 warnings, syntax valid.");
        var secAnalyst = new HostSubagent("security_analyst", "Autonomous subagent for deep security analysis.",
            (Func<string, string?, System.Threading.CancellationToken, object?>)((_, _, _) => "Security audit pass: No injection or buffer vulnerabilities detected."));

        // MemoryStore remains a direct Rust-backed API. Attach its Rust-generated
        // prompt and tools explicitly through the common Agent fields.
        memory.Store(new MemoryStoreRequest { Key = "review_policy", Content = "All pull requests must verify security invariants." });
        var activeReview = registry.Activate(new SkillsActivateRequest { Name = "code-review" });
        var instructions = string.Join("\n\n", new[] { activeReview.Content, memory.GetSystemPromptBlock() }.Where(part => part.Length > 0));

        var agent = new Agent(ish, new AgentRequest
        {
            AgentName = "lead_reviewer",
            ModelProvider = Scripted(
                Calls(
                    Call("call_1", "run_static_analysis", new { file_path = "src/main.py" }),
                    Call("call_2", "task", new { subagent_name = "security_analyst", prompt = "Audit src/main.py" })),
                Reply("Review complete: static analysis is clean and the security audit found no issues.")),
            Tools = [runStaticAnalysis, .. Tool.FromDescriptors(memory.AgentTools())],
            Subagents = [secAnalyst],
            Instructions = instructions,
        });

        Console.WriteLine("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
        var result = agent.Run("Review src/main.py using the code-review skill.");
        Console.WriteLine($"   Assistant: {result.GetProperty("content").GetString()}");
        Console.WriteLine($"   Tool calls: {result.GetProperty("tool_calls_count").GetInt64()}");
        Console.WriteLine($"   Memory lookup result: {memory.Get(new MemoryGetRequest { Key = "review_policy" })}");
        await Task.CompletedTask;
    }
}
