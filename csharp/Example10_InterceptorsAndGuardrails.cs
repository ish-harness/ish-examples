using System;
using Ish.Harness;

namespace Ish.Examples;

public static class Example10_InterceptorsAndGuardrails
{
    public static void Run()
    {
        Console.WriteLine("=== [10] ISH C# Guardrails, Security & Metrics ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        using var checker = ish.GuardrailCreateHandle(new GuardrailCreateRequest { DeniedCommands = ["rm -rf", "drop database"], BlockedKeywords = ["API_SECRET_KEY"] });
        var safe = checker.Check(new GuardrailCheckRequest { Payload = "SELECT * FROM Orders;" }).Violation;
        Console.WriteLine($"Checking safe query: {(safe == null ? "SAFE" : "VIOLATION")}");

        var danger = checker.Check(new GuardrailCheckRequest { Payload = "rm -rf /data" }).Violation;
        Console.WriteLine($"Checking dangerous command: {danger?.Message}");

        using var metrics = ish.MetricsCreateHandle(new MetricsCreateRequest());
        metrics.RecordCall(new MetricsRecordCallRequest { EntityType = "tool", DurationMs = 15.5 });
        metrics.RecordCall(new MetricsRecordCallRequest { EntityType = "agent", DurationMs = 102.3 });
        var snap = metrics.Snapshot();
        Console.WriteLine($"Metrics recorded: {snap.TotalDurationMs} ms total.");
    }
}
