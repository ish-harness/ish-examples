using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 03: Progressive skills. <see cref="Skills"/> discovers agentskills.io skills from disk and discloses them level by
/// level; an <see cref="Agent"/> then composes the activated skill with a tool, a subagent and a <see cref="Memory"/> member.
/// </summary>
public static class Example03_Skills
{
    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 03: Progressive Skills ===");

        // 1. Discover skills adhering to agentskills.io from disk
        var skillsDir = SkillsDir();
        using var registry = new Skills();
        await registry.AddSearchPathAsync(skillsDir);

        var loaded = (await registry.ListAsync()).Skills ?? [];
        Console.WriteLine($"1. Discovered {loaded.Count} skills:");
        foreach (var entry in loaded) Console.WriteLine($"   - {entry[0]}: {entry[1]}");

        // 2. Level 1 Progressive Disclosure: Render system prompt catalog
        Console.WriteLine("2. Level 1 catalog prompt:");
        Console.WriteLine(await registry.PromptTextAsync());

        // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
        var reviewDir = Path.Combine(skillsDir, "code-review");
        var reviewContent = (await registry.GetAsync("code-review")).Content;
        Console.WriteLine("3. Level 2 instructions preview for code-review:");
        Console.WriteLine(Preview(reviewContent!, 160));

        // 4. Level 3 Progressive Disclosure: References & Script Resources
        var refs = await registry.FilesAsync(reviewDir, subdir: "references");
        Console.WriteLine($"4. Level 3 references for code-review: {JsonList(refs)}");
        var checklist = await registry.ReadReferenceAsync(reviewDir, "code-review", refs[0]) ?? "";
        Console.WriteLine($"   {refs[0]} preview:");
        Console.WriteLine(Preview(checklist, 180));
        var scripts = await registry.FilesAsync(Path.Combine(skillsDir, "data-analyst"), subdir: "scripts");
        Console.WriteLine($"   Level 3 scripts for data-analyst: {JsonList(scripts)}");

        // 5. Compose the loaded skill with a tool, a subagent and scoped memory
        var staticAnalysis = new Tool("run_static_analysis", "Run AST analysis on source code.", "file_path: string",
            (args, _) => $"Static analysis for {(string?)args["file_path"]}: 0 warnings, syntax valid.");
        var secAnalyst = new Subagent("security_analyst", "Autonomous subagent for deep security analysis.",
            (_, _) => "Security audit pass: No injection or buffer vulnerabilities detected.");

        // Memory is a Rust-backed object: as an agent member, Rust adds its prompt block and its tools to the run.
        using var memory = new Memory();
        await memory.StoreAsync("review_policy", "All pull requests must verify security invariants.");
        var activeReview = await registry.ActivateAsync("code-review");

        var model = Scripted(
            Calls(
                Call("call_1", "run_static_analysis", new { file_path = "src/main.py" }),
                Call("call_2", "task", new { subagent_name = "security_analyst", prompt = "Audit src/main.py" })),
            Reply("Review complete: static analysis is clean and the security audit found no issues."));
        var agent = new Agent
        {
            Name = "lead_reviewer",
            Instructions = activeReview.Content,
            Tools = [staticAnalysis],
            Subagents = [secAnalyst],
            Memory = memory,
            ModelHandler = (_, _) => model(),
        };

        Console.WriteLine("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
        var result = await agent.RunAsync("Review src/main.py using the code-review skill.");
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        var recalled = await memory.GetAsync("review_policy");
        Console.WriteLine($"   Memory lookup result: {recalled}");
    }
}
