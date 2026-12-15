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

public static class Example09_StreamingAndServer
{
    private static AgentRunRequest AgentRequest(string prompt) => new()
    {
        AgentName = "stream_demo_agent",
        SystemPrompt = "You are a real-time system monitoring assistant.",
        UserPrompt = prompt,
    };

    private static async Task DemoInProcessStreaming(IshClient client, AgentHandlers handlers)
    {
        Console.WriteLine("PART 1: In-Process Real-Time Event Streaming");

        var prompt = "Check current system load and summarize in 2 sentences.";
        Console.WriteLine($"User: {prompt}");

        var tokenCount = 0;
        await using var stream = await client.AgentStreamAsync(AgentRequest(prompt), handlers);
        await foreach (var streamed in stream)
        {
            var eventType = streamed["event_type"].GetString();
            switch (eventType)
            {
                case "token":
                    Console.WriteLine($"   Event: token {streamed["data"].GetString()}");
                    tokenCount++;
                    break;
                case "tool_start":
                case "tool_end":
                    Console.WriteLine($"   Event: {eventType} {streamed["data"].GetProperty("name").GetString()}");
                    break;
                case "done":
                    Console.WriteLine("   Event: done");
                    break;
            }
        }
        Console.WriteLine($"   Streamed {tokenCount} token chunks.");
    }

    private static async Task DemoNativeHttpServer(IshClient client, AgentHandlers handlers)
    {
        Console.WriteLine("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

        var streams = new ConcurrentDictionary<string, AgentStream>();

        // The server calls these handlers: run answers POST /run, stream/stream_next/stream_close
        // feed GET /stream one event at a time.
        JsonElement Run(string name, JsonElement arguments, System.Threading.CancellationToken cancellation)
        {
            var result = client.AgentRun(AgentRequest(arguments.GetProperty("prompt").GetString()!), handlers);
            return JsonSerializer.SerializeToElement(new { content = result.Content, trace_id = result.TraceId });
        }

        JsonElement StreamOpen(string name, JsonElement arguments, System.Threading.CancellationToken cancellation)
        {
            streams[arguments.GetProperty("request_id").GetString()!] = client.AgentStream(AgentRequest(arguments.GetProperty("prompt").GetString()!), handlers);
            return JsonSerializer.SerializeToElement<object?>(null);
        }

        JsonElement StreamNext(string name, JsonElement arguments, System.Threading.CancellationToken cancellation)
        {
            var next = streams[arguments.GetProperty("request_id").GetString()!].Next();
            return JsonSerializer.SerializeToElement(new { events = next is null ? [] : new[] { next }, done = next is null });
        }

        JsonElement StreamClose(string name, JsonElement arguments, System.Threading.CancellationToken cancellation)
        {
            streams.TryRemove(arguments.GetProperty("request_id").GetString()!, out var stream);
            stream!.Close();
            return JsonSerializer.SerializeToElement<object?>(null);
        }

        using var server = await client.OpenHttpServerAsync(
            new HttpServerOpenRequest
            {
                Handlers = ["run", "stream"],
                Options = new HttpServerOptions { Host = "127.0.0.1", Port = 0 },
            },
            new Dictionary<string, ToolHandler>
            {
                ["run"] = ToolHandler.Blocking(Run),
                ["stream"] = ToolHandler.Blocking(StreamOpen),
                ["stream_next"] = ToolHandler.Blocking(StreamNext),
                ["stream_close"] = ToolHandler.Blocking(StreamClose),
            });
        var port = (await server.StartAsync(new HttpServerStartRequest())).Port;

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
            await server.StopAsync(new HttpServerStopRequest());
        }
    }

    public static async Task RunAsync()
    {
        Console.WriteLine("=== Example 09: Streaming & HTTP/SSE Server ===");
        using var client = await IshClient.OpenAsync(new ClientOptions());

        // 1. Custom tool (a stream and the HTTP server call blocking handlers)
        var getSystemLoad = MakeTool("get_system_load", "Check current system CPU and memory load.",
            new { type = "object", properties = new { } },
            _ => "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42");
        var handlers = new AgentHandlers
        {
            Tools = [getSystemLoad],
            Model = Scripted(
                Calls(Call("get_system_load", new { })),
                Reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
                Reply("15 * 8 is 120."),
                Reply("Bonjour !")),
        };
        await DemoInProcessStreaming(client, handlers);
        await DemoNativeHttpServer(client, handlers);
    }
}
