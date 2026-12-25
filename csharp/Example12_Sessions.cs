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
        Console.WriteLine($"Session: {session.Id()}");
        return Task.CompletedTask;
    }
}
