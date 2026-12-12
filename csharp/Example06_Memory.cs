using System;
using Ish.Harness;

namespace Ish.Examples;

public static class Example06_Memory
{
    public static void Run()
    {
        Console.WriteLine("=== [06] ISH C# Scoped MemoryStore & AGENTS.md ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var memory = new MemoryStore(ish);

        memory.Store(new MemoryStoreRequest { Key = "db_host", Content = "prod-cluster.internal:5432", Scope = "global" });
        memory.Store(new MemoryStoreRequest { Key = "preferred_lang", Content = "C# / .NET 10", Scope = "user" });

        var dbHost = memory.Get(new MemoryGetRequest { Key = "db_host", Scope = "global" });
        Console.WriteLine($"Retrieved memory: global:db_host = '{dbHost}'");

        var search = memory.Search(new MemorySearchRequest { Query = "cluster" });
        Console.WriteLine($"Search results count: {search.Results.Count}");
    }
}
