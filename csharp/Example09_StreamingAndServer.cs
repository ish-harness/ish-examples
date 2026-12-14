using System;
using System.Collections.Generic;
using System.Net.Http;
using System.Runtime.CompilerServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

public static class Example09_StreamingAndServer
{
    private static async Task DemoInProcessStreaming(Agent agent)
    {
        Console.WriteLine("PART 1: In-Process Real-Time Event Streaming");
        var prompt = "Check current system load and summarize in 2 sentences.";
        Console.WriteLine($"User: {prompt}");

        var tokenCount = 0;
        await foreach (var streamed in agent.StreamAsync(prompt))
        {
            switch (streamed.EventType)
            {
                case "token":
                    Console.WriteLine($"   Event: token {streamed.Data!.Value.GetString()}");
                    tokenCount++;
                    break;
                case "tool_start":
                case "tool_end":
                    Console.WriteLine($"   Event: {streamed.EventType} {streamed.Data!.Value.GetProperty("name").GetString()}");
                    break;
                case "done":
                    Console.WriteLine("   Event: done");
                    break;
            }
        }
        Console.WriteLine($"   Streamed {tokenCount} token chunks.");
    }

    /// <summary>The event as Rust's JSON object, the form an HTTP stream producer yields.</summary>
    private static JsonNode? EventNode(StreamEvent streamed) => new JsonObject
    {
        ["event_type"] = streamed.EventType,
        ["data"] = streamed.Data is null ? null : JsonNode.Parse(streamed.Data.Value.GetRawText()),
        ["event_id"] = streamed.EventId,
        ["sequence"] = streamed.Sequence,
        ["session_id"] = streamed.SessionId,
        ["tool_call_id"] = streamed.ToolCallId,
        ["trace_id"] = streamed.TraceId,
    };

    private static async IAsyncEnumerable<JsonNode?> StreamEvents(Agent agent, string prompt, [EnumeratorCancellation] CancellationToken cancellation)
    {
        await foreach (var streamed in agent.StreamAsync(prompt, cancellation))
            yield return EventNode(streamed);
    }

    private static async Task DemoNativeHttpServer(IshClient ish, Agent agent)
    {
        Console.WriteLine("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

        using var server = new AgentHttpServer(ish, new HttpAgentAdapter
        {
            RunAsync = async (prompt, cancellation) => JsonNode.Parse((await agent.RunAsync(prompt, cancellation)).GetRawText()),
            StreamAsync = (prompt, cancellation) => StreamEvents(agent, prompt, cancellation),
        }, new HttpServerOptions { Host = "127.0.0.1", Port = 0 });
        var port = server.Start().Port;
        using var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}") };

        try
        {
            // 1. Health check
            var health = await http.GetAsync("/health");
            Console.WriteLine($"1. GET /health -> Status {(int)health.StatusCode}: {Canonical(JsonNode.Parse(await health.Content.ReadAsStringAsync()))}");

            // 2. Synchronous run endpoint
            var run = await http.PostAsync("/run", new StringContent("{\"prompt\":\"What is 15 * 8?\"}", Encoding.UTF8, "application/json"));
            var runData = JsonNode.Parse(await run.Content.ReadAsStringAsync())!;
            Console.WriteLine($"2. POST /run -> Status {(int)run.StatusCode}");
            Console.WriteLine($"   Output: {runData["content"]}");
            Console.WriteLine($"   Trace recorded: {(!string.IsNullOrEmpty((string?)runData["trace_id"])).ToString().ToLowerInvariant()}");

            // 3. Server-Sent Events (SSE) streaming endpoint
            var sse = await http.GetAsync("/stream?prompt=Say+hello+in+French");
            var contentType = (sse.Content.Headers.ContentType?.MediaType) ?? "";
            Console.WriteLine($"3. GET /stream (Server-Sent Events) -> Status {(int)sse.StatusCode} ({contentType})");
            var events = new List<string>();
            var tokenText = "";
            foreach (var line in (await sse.Content.ReadAsStringAsync()).Split('\n'))
            {
                if (line.StartsWith("event:", StringComparison.Ordinal)) events.Add(line["event:".Length..].Trim());
                else if (line.StartsWith("data:", StringComparison.Ordinal) && events.Count > 0 && events[^1] == "token")
                    tokenText = (string?)JsonNode.Parse(line["data:".Length..])!["data"] ?? "";
            }
            Console.WriteLine($"   SSE events: {string.Join(", ", events)}");
            Console.WriteLine($"   SSE token data: {tokenText}");
        }
        finally
        {
            await server.StopAsync();
        }
    }

    public static async Task RunAsync()
    {
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());

        // 1. Custom tool
        var getSystemLoad = MakeTool("get_system_load", "Check current system CPU and memory load.",
            new { type = "object", properties = new { } },
            _ => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42");
        var agent = new Agent(ish, new AgentRequest
        {
            AgentName = "stream_demo_agent",
            ModelProvider = Scripted(
                Calls(Call("call_1", "get_system_load", new { })),
                Reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
                Reply("15 * 8 is 120."),
                Reply("Bonjour !")),
            Instructions = "You are a real-time system monitoring assistant.",
            Tools = [getSystemLoad],
        });

        Console.WriteLine("=== Example 09: Streaming & HTTP/SSE Server ===");
        await DemoInProcessStreaming(agent);
        await DemoNativeHttpServer(ish, agent);
    }
}
