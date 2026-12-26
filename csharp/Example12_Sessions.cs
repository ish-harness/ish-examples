using System;
using System.Threading.Tasks;
using Ish.Harness;
using Ish.Harness.Types;

namespace Ish.Examples;

public static class Example12_Sessions
{
    public static Task RunAsync()
    {
        using var session = new Agent().StartSession(mode: SessionMode.Readonly);
        var sessionId = session.Id(); // names the stored session; it differs on every run
        Console.WriteLine($"Session opened: {(string.IsNullOrEmpty(sessionId) ? "no" : "yes")}");
        return Task.CompletedTask;
    }
}
