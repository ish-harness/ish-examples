using System;
using System.IO;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 06: Scoped memory and AGENTS.md. A Rust-backed <see cref="Memory"/> stores, recalls and searches scoped entries,
/// then joins an <see cref="Agent"/> as a member (Rust adds its prompt block and tools); <see cref="AgentsMd"/> loads a
/// repository's AGENTS.md and records a pitfall in it.
/// </summary>
public static class Example06_Memory
{
    // The tools Rust adds to an agent given a Memory (the catalog of the internal memory.agent_tools operation).
    private static readonly string[] MemoryTools = ["recall_memory", "persist_memory"];

    private static async Task DemoScopedMemory()
    {
        Console.WriteLine("=== Example 06: Scoped Memory & AGENTS.md ===");
        Console.WriteLine("PART 1: Rust-backed Scoped In-Memory Store");

        // Memory is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        using var store = new Memory();

        // 1. Store memories across different scopes
        foreach (var (key, content, scope) in new[]
        {
            ("user_name", "Dr. Eleanor Vance", "user"),
            ("preferred_format", "Bullet points with LaTeX math", "user"),
            ("db_host", "prod-cluster.internal:5432", "global"),
            ("session_context", "Debugging memory leak in worker pool", "thread"),
        })
        {
            await store.StoreAsync(key, content, scope: scope);
        }
        Console.WriteLine("1. Stored memories in the Rust-backed scoped store.");

        // 2. Retrieve memories by key
        Console.WriteLine("2. Direct memory recall by key:");
        foreach (var key in new[] { "user_name", "preferred_format" })
        {
            var value = await store.GetAsync(key, scope: "user");
            Console.WriteLine($"   user:{key} -> '{value}'");
        }

        // 3. Substring search across all scopes
        Console.WriteLine("3. Substring search across all scopes:");
        foreach (var r in (await store.SearchAsync("cluster")).Results ?? [])
            Console.WriteLine($"   Found [{(r.Scope ?? "").ToUpperInvariant()}] {r.Key} = {r.Content}");

        // 4. Give the memory to the agent: Rust adds its prompt block and its tools; a scripted model uses the tools.
        Console.WriteLine("4. Attaching Rust-generated memory instructions and tools explicitly:");
        Console.WriteLine($"   Agent tools: {string.Join(", ", MemoryTools)}");
        var model = Scripted(
            Calls(
                Call("call_1", "recall_memory", new { query = "preferred_format", scope = "user" }),
                Call("call_2", "persist_memory", new { key = "last_question", content = "Asked for the preferred output format", scope = "thread" })),
            Reply("Your preferred output format is bullet points with LaTeX math."));
        var prompt = "What is my preferred output format?";
        var agent = new Agent
        {
            Name = "memory_assistant",
            Instructions = "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
            Memory = store,
            ModelHandler = (_, _) => model(),
        };
        Console.WriteLine($"   User: {prompt}");
        var result = await agent.RunAsync(prompt);
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        var persisted = await store.GetAsync("last_question", scope: "thread");
        Console.WriteLine($"   Memory persisted by the agent: {persisted}");
    }

    private static async Task DemoAgentsMd(string directory)
    {
        Console.WriteLine("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        var file = Path.Combine(directory, "AGENTS.md");
        // Write initial conventions
        File.WriteAllText(file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        using var repoMem = new AgentsMd { Path = file };
        Console.WriteLine("1. Initial Loaded AGENTS.md:");
        Console.WriteLine(await repoMem.LoadAsync());

        // Record newly learned pitfall
        Console.WriteLine("2. Recording new pitfall observed during execution...");
        await repoMem.AppendPitfallAsync("Never mutate shared dictionary in place during concurrent coroutines.",
            context: "Worker pool race condition");

        Console.WriteLine("3. Updated AGENTS.md with Pitfalls Section:");
        Console.WriteLine(await repoMem.LoadAsync());
    }

    public static async Task RunAsync()
    {
        await DemoScopedMemory();
        var directory = Directory.CreateTempSubdirectory("ish-memory-demo-").FullName;
        try { await DemoAgentsMd(directory); }
        finally { Directory.Delete(directory, true); }
    }
}
