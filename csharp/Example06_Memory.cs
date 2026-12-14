using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example06_Memory
{
    private static async Task DemoScopedMemory(IshClient ish)
    {
        Console.WriteLine("=== Example 06: Scoped Memory & AGENTS.md ===");
        Console.WriteLine("PART 1: Rust-backed Scoped In-Memory Store");

        // MemoryStore is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        using var store = new MemoryStore(ish);

        // 1. Store memories across different scopes
        store.Store(new MemoryStoreRequest { Key = "user_name", Content = "Dr. Eleanor Vance", Scope = "user" });
        store.Store(new MemoryStoreRequest { Key = "preferred_format", Content = "Bullet points with LaTeX math", Scope = "user" });
        store.Store(new MemoryStoreRequest { Key = "db_host", Content = "prod-cluster.internal:5432", Scope = "global" });
        store.Store(new MemoryStoreRequest { Key = "session_context", Content = "Debugging memory leak in worker pool", Scope = "thread" });
        Console.WriteLine("1. Stored memories in the Rust-backed scoped store.");

        // 2. Retrieve memories by key
        Console.WriteLine("2. Direct memory recall by key:");
        Console.WriteLine($"   user:user_name -> '{store.Get(new MemoryGetRequest { Key = "user_name", Scope = "user" })}'");
        Console.WriteLine($"   user:preferred_format -> '{store.Get(new MemoryGetRequest { Key = "preferred_format", Scope = "user" })}'");

        // 3. Substring search across all scopes
        Console.WriteLine("3. Substring search across all scopes:");
        foreach (var entry in store.Search(new MemorySearchRequest { Query = "cluster" }).Results)
            Console.WriteLine($"   Found [{entry.Scope.ToUpperInvariant()}] {entry.Key} = {entry.Content}");

        // 4. Integrate memory through the common Agent fields; a scripted model uses the memory tools
        Console.WriteLine("4. Attaching Rust-generated memory instructions and tools explicitly:");
        var tools = Tool.FromDescriptors(store.AgentTools());
        Console.WriteLine($"   Agent tools: {string.Join(", ", tools.Select(item => item.Name))}");
        var instructions = string.Join("\n\n", new[]
        {
            "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
            store.GetSystemPromptBlock(),
        }.Where(part => part.Length > 0));
        var agent = new Agent(ish, new AgentRequest
        {
            AgentName = "memory_assistant",
            ModelProvider = Scripted(
                Calls(
                    Call("call_1", "recall_memory", new { query = "preferred_format", scope = "user" }),
                    Call("call_2", "persist_memory", new { key = "last_question", content = "Asked for the preferred output format", scope = "thread" })),
                Reply("Your preferred output format is bullet points with LaTeX math.")),
            Instructions = instructions,
            Tools = [.. tools],
        });
        var prompt = "What is my preferred output format?";
        Console.WriteLine($"   User: {prompt}");
        var result = await agent.RunAsync(prompt);
        Console.WriteLine($"   Assistant: {result.GetProperty("content").GetString()}");
        Console.WriteLine($"   Tool calls: {result.GetProperty("tool_calls_count").GetInt64()}");
        Console.WriteLine($"   Memory persisted by the agent: {store.Get(new MemoryGetRequest { Key = "last_question", Scope = "thread" })}");
    }

    private static void DemoAgentsMd(IshClient ish, string directory)
    {
        Console.WriteLine("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        var file = Path.Combine(directory, "AGENTS.md");
        // Write initial conventions
        File.WriteAllText(file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        using var repoMem = new AgentsMdMemory(ish, new AgentsMdCreateRequest { Path = file });
        Console.WriteLine("1. Initial Loaded AGENTS.md:");
        Console.WriteLine(repoMem.Load());

        // Record newly learned pitfall
        Console.WriteLine("2. Recording new pitfall observed during execution...");
        repoMem.AppendPitfall(new AgentsMdAppendPitfallRequest
        {
            Pitfall = "Never mutate shared dictionary in place during concurrent coroutines.",
            Context = "Worker pool race condition",
        });

        Console.WriteLine("3. Updated AGENTS.md with Pitfalls Section:");
        Console.WriteLine(repoMem.Load());
    }

    public static async Task RunAsync()
    {
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        await DemoScopedMemory(ish);
        var directory = Directory.CreateTempSubdirectory("ish-memory-demo-").FullName;
        try { DemoAgentsMd(ish, directory); }
        finally { Directory.Delete(directory, true); }
    }
}
