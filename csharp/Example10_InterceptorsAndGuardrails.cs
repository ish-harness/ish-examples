using System;
using Ish.Harness;

namespace Ish.Examples;

public static class Example10_InterceptorsAndGuardrails
{
    public static void Run()
    {
        Console.WriteLine("=== [10] ISH C# Guardrails, Security & Metrics ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var checker = new GuardrailChecker(ish, ["rm -rf", "drop database"], ["API_SECRET_KEY"]);
        var safe = checker.Check("SELECT * FROM Orders;");
        Console.WriteLine($"Checking safe query: {(safe == null ? "SAFE" : "VIOLATION")}");

        var danger = checker.Check("rm -rf /data");
        Console.WriteLine($"Checking dangerous command: {danger?.GetProperty("message").GetString()}");

        using var metrics = new Metrics(ish);
        metrics.RecordCall("tool", 15.5);
        metrics.RecordCall("agent", 102.3);
        var snap = metrics.Snapshot();
        Console.WriteLine($"Metrics recorded: {snap.GetProperty("total_duration_ms").GetDouble()} ms total.");
    }
}
