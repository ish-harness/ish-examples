using System;
using System.Linq;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 14: save session messages to PostgreSQL automatically. Set ISH_POSTGRES_URL to a postgres:// connection
/// string. An <see cref="Agent"/> with a <see cref="Persistence"/> and a session id loads the session's messages before a
/// run and saves the new ones after it; the application writes no save loop.
/// </summary>
public static class Example14_PostgresSessions
{
    // One run with its own Persistence and Agent, as after a restart; returns the stored roles.
    private static async Task<string> AskAsync(string url, string sessionId, string prompt, string answer)
    {
        using var persistence = new Persistence(path: url);
        // A scripted host model keeps the example free of model keys.
        var model = Scripted(Reply(answer));
        var agent = new Agent { Persistence = persistence, SessionId = sessionId, ModelHandler = (_, _) => model() };
        await agent.RunAsync(prompt);
        var messages = await persistence.SessionMessagesAsync(sessionId);
        return string.Join(", ", messages.Select(message => message.Role));
    }

    public static async Task RunAsync()
    {
        var url = Environment.GetEnvironmentVariable("ISH_POSTGRES_URL");
        if (string.IsNullOrEmpty(url))
        {
            Console.WriteLine("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.");
            return;
        }
        var sessionId = $"example-14-{DateTime.UtcNow.Ticks}"; // a new session for every invocation
        var first = await AskAsync(url, sessionId, "Remember that my name is Ada.", "Noted.");
        Console.WriteLine($"Saved after the first run: {first}");
        var second = await AskAsync(url, sessionId, "What is my name?", "Your name is Ada.");
        Console.WriteLine($"Saved after the second run: {second}");
    }
}
