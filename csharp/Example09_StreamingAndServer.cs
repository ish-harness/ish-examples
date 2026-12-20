using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using Ish.Harness;
using static Ish.Examples.Helpers;

namespace Ish.Examples;

/// <summary>
/// Example 09: Streaming and the HTTP/SSE server. An <see cref="Agent"/>'s <see cref="AgentStream"/> delivers token and tool
/// events in process; <see cref="HttpServer"/> serves the same agent over GET /health, POST /run and GET /stream (SSE),
/// calling plain <see cref="Tool"/> functions. A scripted host model (the ModelHandler member) keeps it offline.
/// </summary>
public static class Example09_StreamingAndServer
{
    private static async Task DemoInProcessStreaming(Agent agent)
    {
        Console.WriteLine("PART 1: In-Process Real-Time Event Streaming");

        var prompt = "Check current system load and summarize in 2 sentences.";
        Console.WriteLine($"User: {prompt}");

        var tokenCount = 0;
        await using var stream = await agent.StreamAsync(prompt);
        await foreach (var streamed in stream)
        {
            var eventType = streamed.EventType;
            switch (eventType)
            {
                case "token":
                    Console.WriteLine($"   Event: token {(string?)Json(streamed.Data)}");
                    tokenCount++;
                    break;
                case "tool_start":
                case "tool_end":
                    Console.WriteLine($"   Event: {eventType} {(string?)Json(streamed.Data)!["name"]}");
                    break;
                case "done":
                    Console.WriteLine("   Event: done");
                    break;
            }
        }
        Console.WriteLine($"   Streamed {tokenCount} token chunks.");
    }

    private static async Task DemoNativeHttpServer(Agent agent)
    {
        Console.WriteLine("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)");

        var streams = new ConcurrentDictionary<string, AgentStream>();

        // The server calls these functions: run answers POST /run, stream/stream_next/stream_close
        // feed GET /stream one event at a time.
        var run = new Tool("run", "Answer POST /run.", "prompt: string", (arguments, _) =>
        {
            var result = agent.Run((string)arguments["prompt"]!);
            return new { content = result.Content, trace_id = result.TraceId };
        });
        var streamOpen = new Tool("stream", "Open the stream of GET /stream.", "request_id: string, prompt: string", (arguments, _) =>
        {
            streams[(string)arguments["request_id"]!] = agent.Stream((string)arguments["prompt"]!);
            return null!;
        });
        var streamNext = new Tool("stream_next", "Pull the next event of GET /stream.", "request_id: string", (arguments, _) =>
        {
            var next = streams[(string)arguments["request_id"]!].Next();
            return new { events = next is null ? [] : new[] { next }, done = next is null };
        });
        var streamClose = new Tool("stream_close", "Close the stream of GET /stream.", "request_id: string", (arguments, _) =>
        {
            streams.TryRemove((string)arguments["request_id"]!, out var stream);
            stream!.Close();
            return null!;
        });

        using var server = new HttpServer([run, streamOpen, streamNext, streamClose], host: "127.0.0.1", port: 0);
        var port = (await server.StartAsync()).Port;

        try
        {
            using var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{port}"), Timeout = TimeSpan.FromSeconds(15) };

            // 1. Health check
            var healthResp = await http.GetAsync("/health");
            healthResp.EnsureSuccessStatusCode();
            var health = Canonical(JsonSerializer.Deserialize<JsonElement>(await healthResp.Content.ReadAsStringAsync()));
            Console.WriteLine($"1. GET /health -> Status {(int)healthResp.StatusCode}: {health}");

            // 2. Synchronous run endpoint
            var runResp = await http.PostAsync("/run", new StringContent("{\"prompt\":\"What is 15 * 8?\"}", Encoding.UTF8, "application/json"));
            runResp.EnsureSuccessStatusCode();
            var runData = JsonSerializer.Deserialize<JsonElement>(await runResp.Content.ReadAsStringAsync());
            Console.WriteLine($"2. POST /run -> Status {(int)runResp.StatusCode}");
            Console.WriteLine($"   Output: {runData.GetProperty("content").GetString()}");
            Console.WriteLine($"   Trace recorded: {(!string.IsNullOrEmpty(runData.GetProperty("trace_id").GetString())).ToString().ToLowerInvariant()}");

            // 3. Server-Sent Events (SSE) streaming endpoint
            using var sseResp = await http.GetAsync("/stream?prompt=Say+hello+in+French", HttpCompletionOption.ResponseHeadersRead);
            sseResp.EnsureSuccessStatusCode();
            var contentType = sseResp.Content.Headers.ContentType?.MediaType ?? "";
            Console.WriteLine($"3. GET /stream (Server-Sent Events) -> Status {(int)sseResp.StatusCode} ({contentType})");
            var events = new List<string>();
            var tokenText = "";
            using var reader = new System.IO.StreamReader(await sseResp.Content.ReadAsStreamAsync());
            while (await reader.ReadLineAsync() is { } line)
            {
                if (line.StartsWith("event:", StringComparison.Ordinal)) events.Add(line["event:".Length..].Trim());
                else if (line.StartsWith("data:", StringComparison.Ordinal) && events.Count > 0 && events[^1] == "token")
                    tokenText = JsonSerializer.Deserialize<JsonElement>(line["data:".Length..]).GetProperty("data").GetString() ?? "";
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
        Console.WriteLine("=== Example 09: Streaming & HTTP/SSE Server ===");

        // 1. Custom tool (a stream and the HTTP server call blocking functions)
        var getSystemLoad = new Tool("get_system_load", "Check current system CPU and memory load.", "",
            (_, _) => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42");
        var model = Scripted(
            Calls(Call("call_1", "get_system_load", new { })),
            Reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
            Reply("15 * 8 is 120."),
            Reply("Bonjour !"));
        var agent = new Agent
        {
            Name = "stream_demo_agent",
            Instructions = "You are a real-time system monitoring assistant.",
            Tools = [getSystemLoad],
            ModelHandler = (_, _) => model(),
        };
        await DemoInProcessStreaming(agent);
        await DemoNativeHttpServer(agent);
    }
}
