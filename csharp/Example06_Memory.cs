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

        memory.Store("db_host", "prod-cluster.internal:5432", "global");
        memory.Store("preferred_lang", "C# / .NET 10", "user");

        var dbHost = memory.Get("db_host", "global");
        Console.WriteLine($"Retrieved memory: global:db_host = '{dbHost}'");

        var search = memory.Search("cluster");
        Console.WriteLine($"Search results count: {search.Entries.Count}");
    }
}
