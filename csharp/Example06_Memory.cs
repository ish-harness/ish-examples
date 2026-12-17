using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example06_Memory
{
    private static async Task DemoScopedMemory(IshClient client)
    {
        Console.WriteLine("=== Example 06: Scoped Memory & AGENTS.md ===");
        Console.WriteLine("PART 1: Rust-backed Scoped In-Memory Store");

        // MemoryStore is process-local. Use a separate durable workflow or
        // application storage layer when memories must survive process restarts.
        using var store = await MemoryStore.CreateAsync(client, new MemoryCreateRequest());

        // 1. Store memories across different scopes
        foreach (var (key, content, scope) in new[]
        {
            ("user_name", "Dr. Eleanor Vance", "user"),
            ("preferred_format", "Bullet points with LaTeX math", "user"),
            ("db_host", "prod-cluster.internal:5432", "global"),
            ("session_context", "Debugging memory leak in worker pool", "thread"),
        })
        {
            await store.StoreAsync(new MemoryStoreRequest { Key = key, Content = content, Scope = scope });
        }
        Console.WriteLine("1. Stored memories in the Rust-backed scoped store.");

        // 2. Retrieve memories by key
        Console.WriteLine("2. Direct memory recall by key:");
        foreach (var key in new[] { "user_name", "preferred_format" })
        {
            var value = (await store.GetAsync(new MemoryGetRequest { Key = key, Scope = "user" })).Value;
            Console.WriteLine($"   user:{key} -> '{value}'");
        }

        // 3. Substring search across all scopes
        Console.WriteLine("3. Substring search across all scopes:");
        foreach (var r in (await store.SearchAsync(new MemorySearchRequest { Query = "cluster" })).Results ?? [])
            Console.WriteLine($"   Found [{(r.Scope ?? "").ToUpperInvariant()}] {r.Key} = {r.Content}");

        // 4. Integrate memory through the request fields; a scripted model uses the memory tools
        Console.WriteLine("4. Attaching Rust-generated memory instructions and tools explicitly:");
        var tools = (await store.AgentToolsAsync(new MemoryAgentToolsRequest())).Tools ?? [];
        Console.WriteLine($"   Agent tools: {string.Join(", ", tools.Select(item => item.Name))}");
        var promptBlock = (await store.GetSystemPromptBlockAsync(new MemoryPromptRequest())).PromptBlock;
        var prompt = "What is my preferred output format?";
        var request = new AgentRunRequest
        {
            AgentName = "memory_assistant",
            SystemPrompt = string.Join("\n\n", new[]
            {
                "You are an assistant with scoped memory. Always call recall_memory to look up user preferences before answering.",
                promptBlock,
            }.Where(part => !string.IsNullOrEmpty(part))),
            UserPrompt = prompt,
            Tools = tools,
        };
        var handlers = new AgentHandlers
        {
            Model = Scripted(
                Calls(
                    Call("call_1", "recall_memory", new { query = "preferred_format", scope = "user" }),
                    Call("call_2", "persist_memory", new { key = "last_question", content = "Asked for the preferred output format", scope = "thread" })),
                Reply("Your preferred output format is bullet points with LaTeX math.")),
        };
        Console.WriteLine($"   User: {prompt}");
        var result = await client.AgentRunAsync(request, handlers);
        Console.WriteLine($"   Assistant: {result.Content}");
        Console.WriteLine($"   Tool calls: {result.ToolCallsCount}");
        var persisted = (await store.GetAsync(new MemoryGetRequest { Key = "last_question", Scope = "thread" })).Value;
        Console.WriteLine($"   Memory persisted by the agent: {persisted}");
    }

    private static async Task DemoAgentsMd(IshClient client, string directory)
    {
        Console.WriteLine("PART 2: AGENTS.md Repository Memory & Automated Pitfall Recording");

        var file = Path.Combine(directory, "AGENTS.md");
        // Write initial conventions
        File.WriteAllText(file, "# Project Conventions\n\n- All API endpoints must return ISO 8601 timestamps.\n- Use async def for all I/O calls.\n");

        using var repoMem = await AgentsMdMemory.CreateAsync(client, new AgentsMdCreateRequest { Path = file });
        Console.WriteLine("1. Initial Loaded AGENTS.md:");
        Console.WriteLine((await repoMem.LoadAsync(new AgentsMdLoadRequest())).Content);

        // Record newly learned pitfall
        Console.WriteLine("2. Recording new pitfall observed during execution...");
        await repoMem.AppendPitfallAsync(new AgentsMdAppendPitfallRequest
        {
            Pitfall = "Never mutate shared dictionary in place during concurrent coroutines.",
            Context = "Worker pool race condition",
        });

        Console.WriteLine("3. Updated AGENTS.md with Pitfalls Section:");
        Console.WriteLine((await repoMem.LoadAsync(new AgentsMdLoadRequest())).Content);
    }

    public static async Task RunAsync()
    {
        using var client = await IshClient.OpenAsync(new ClientOptions());
        await DemoScopedMemory(client);
        var directory = Directory.CreateTempSubdirectory("ish-memory-demo-").FullName;
        try { await DemoAgentsMd(client, directory); }
        finally { Directory.Delete(directory, true); }
    }
}
