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
        using var client = await IshClient.OpenAsync(new ClientOptions());

        // 1. Discover skills adhering to agentskills.io from disk
        var skillsDir = SkillsDir();
        using var registry = await SkillCatalog.CreateAsync(client, new SkillsCreateRequest());
        await registry.AddSearchPathAsync(new SkillsAddSearchPathRequest { Path = skillsDir });

        var loaded = (await registry.ListAsync(new SkillsListRequest())).Skills ?? [];
        Console.WriteLine($"1. Discovered {loaded.Count} skills:");
        foreach (var entry in loaded) Console.WriteLine($"   - {entry[0]}: {entry[1]}");

        // 2. Level 1 Progressive Disclosure: Render system prompt catalog
        Console.WriteLine("2. Level 1 catalog prompt:");
        Console.WriteLine((await registry.GetCatalogPromptAsync(new SkillsPromptRequest())).Prompt);

        // 3. Level 2 Progressive Disclosure: On-demand instruction inspection
        var reviewDir = Path.Combine(skillsDir, "code-review");
        var reviewContent = (await registry.GetAsync(new SkillsGetRequest { Name = "code-review" })).Content;
        Console.WriteLine("3. Level 2 instructions preview for code-review:");
        Console.WriteLine(Preview(reviewContent!, 160));

        // 4. Level 3 Progressive Disclosure: References & Script Resources
        var refs = (await registry.ListFilesAsync(new SkillsListFilesRequest { SkillDir = reviewDir, Subdir = "references" })).Files ?? [];
        Console.WriteLine($"4. Level 3 references for code-review: {JsonList(refs)}");
        var checklist = (await registry.ReadReferenceAsync(new SkillsReadReferenceRequest { SkillDir = reviewDir, SkillName = "code-review", RelativePath = refs[0] })).Content ?? "";
        Console.WriteLine($"   {refs[0]} preview:");
        Console.WriteLine(Preview(checklist, 180));
        var scripts = (await registry.ListFilesAsync(new SkillsListFilesRequest { SkillDir = Path.Combine(skillsDir, "data-analyst"), Subdir = "scripts" })).Files ?? [];
        Console.WriteLine($"   Level 3 scripts for data-analyst: {JsonList(scripts)}");

        // 5. Compose the loaded skill with a host tool, a host subagent and scoped memory
        var staticAnalysis = MakeTool("run_static_analysis", "Run AST analysis on source code.",
            new { type = "object", properties = new { file_path = new { type = "string" } }, required = new[] { "file_path" } },
            args => $"Static analysis for {args.GetProperty("file_path").GetString()}: 0 warnings, syntax valid.");
        var secAnalyst = MakeSubagent("security_analyst", "Autonomous subagent for deep security analysis.",
            _ => "Security audit pass: No injection or buffer vulnerabilities detected.");

        // MemoryStore is a Rust-backed handle: its prompt block and tool descriptors go into the request.
        using var memory = await MemoryStore.CreateAsync(client, new MemoryCreateRequest());
        await memory.StoreAsync(new MemoryStoreRequest { Key = "review_policy", Content = "All pull requests must verify security invariants." });
        var activeReview = await registry.ActivateAsync(new SkillsActivateRequest { Name = "code-review" });
        var memoryPrompt = (await memory.GetSystemPromptBlockAsync(new MemoryPromptRequest())).PromptBlock;
        var instructions = string.Join("\n\n", new[] { activeReview.Content, memoryPrompt }.Where(part => !string.IsNullOrEmpty(part)));
        var memoryTools = (await memory.AgentToolsAsync(new MemoryAgentToolsRequest())).Tools;

        var model = Scripted(
            Calls(
                Call("call_1", "run_static_analysis", new { file_path = "src/main.py" }),
                Call("call_2", "task", new { subagent_name = "security_analyst", prompt = "Audit src/main.py" })),
            Reply("Review complete: static analysis is clean and the security audit found no issues."));
        var request = new AgentRunRequest
        {
            AgentName = "lead_reviewer",
            SystemPrompt = instructions,
            UserPrompt = "Review src/main.py using the code-review skill.",
            Tools = memoryTools,
        };
        var handlers = new AgentHandlers { Tools = [staticAnalysis], HostSubagents = [secAnalyst], Model = model };

        Console.WriteLine("5. Agent lead_reviewer composes the skill, a host tool, a host subagent and scoped memory");
        var result = await client.AgentRunAsync(request, handlers);
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        var recalled = (await memory.GetAsync(new MemoryGetRequest { Key = "review_policy" })).Value;
        Console.WriteLine($"   Memory lookup result: {recalled}");
    }
}
