package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.*;
import io.github.ishharness.types.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Example 09: Real-Time Streaming &amp; Zero-Dependency HTTP/SSE Server.
 *
 * <ul>
 *   <li>In-process real-time token and tool event streaming through an AgentStream (agent.stream)
 *   <li>Native HTTP &amp; SSE API server (HttpServer over the Rust HTTP server, its handlers plain tools)
 *   <li>Making client requests to GET /health, POST /run, and GET /stream (SSE)
 *   <li>A scripted host model, so it runs offline
 * </ul>
 */
public final class Example09_StreamingAndServer {
    // 1. Custom tool (a stream and the HTTP server call blocking functions)
    static Object getSystemLoad(ObjectNode arguments, Cancellation cancellation) {
        return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42";
    }

    private static final Helpers.Script MODEL = scripted(
        calls(call("call_1", "get_system_load", Map.of())),
        reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
        reply("15 * 8 is 120."),
        reply("Bonjour !"));

    // One agent value serves the in-process stream and every server request.
    private static final Agent AGENT = new Agent()
        .withName("stream_demo_agent")
        .withInstructions("You are a real-time system monitoring assistant.")
        .withTools(List.of(new Tool("get_system_load", "Check current system CPU and memory load.", "",
            Example09_StreamingAndServer::getSystemLoad)))
        .withModelHandler(MODEL::answer);

    private static void demoInProcessStreaming() {
        System.out.println("PART 1: In-Process Real-Time Event Streaming");

        String prompt = "Check current system load and summarize in 2 sentences.";
        System.out.println("User: " + prompt);

        int tokenCount = 0;
        try (AgentStream stream = AGENT.stream(prompt)) {
            for (StreamEvent event : stream) {
                String type = event.getEventType();
                JsonNode data = node(event.getData());
                if (type.equals("token")) {
                    System.out.println("   Event: token " + data.asText());
                    tokenCount++;
                } else if (type.equals("tool_start") || type.equals("tool_end")) {
                    System.out.println("   Event: " + type + " " + data.path("name").asText());
                } else if (type.equals("done")) {
                    System.out.println("   Event: done");
                }
            }
        }
        System.out.println("   Streamed " + tokenCount + " token chunks.");
    }

    private static void demoNativeHttpServer() throws Exception {
        System.out.println("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)");

        Map<String, AgentStream> streams = new ConcurrentHashMap<>();

        // The server calls these tools by name: run answers POST /run, stream/stream_next/stream_close
        // feed GET /stream one event at a time.
        var run = new Tool("run", "Answer POST /run.", "prompt: string", (arguments, cancellation) -> {
            var result = AGENT.run(arguments.get("prompt").asText());
            return node(Map.of("content", result.getContent(), "trace_id", result.getTraceId()));
        });
        var streamOpen = new Tool("stream", "Open the stream of GET /stream.", "request_id: string, prompt: string",
            (arguments, cancellation) -> {
                streams.put(arguments.get("request_id").asText(), AGENT.stream(arguments.get("prompt").asText()));
                return NullNode.instance;
            });
        var streamNext = new Tool("stream_next", "Pull the next event of GET /stream.", "request_id: string",
            (arguments, cancellation) -> {
                var event = streams.get(arguments.get("request_id").asText()).next();
                List<StreamEvent> events = new ArrayList<>();
                event.ifPresent(events::add);
                return node(Map.of("events", events, "done", event.isEmpty()));
            });
        var streamClose = new Tool("stream_close", "Close the stream of GET /stream.", "request_id: string",
            (arguments, cancellation) -> {
                streams.remove(arguments.get("request_id").asText()).close();
                return NullNode.instance;
            });

        try (HttpServer server = new HttpServer(List.of(run, streamOpen, streamNext, streamClose),
            new HttpServerOptionsInit().withHost("127.0.0.1").withPort(0L))) {
            long port = server.start().getPort();
            try {
                HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
                String base = "http://127.0.0.1:" + port;

                // 1. Health check
                var healthResp = http.send(HttpRequest.newBuilder(URI.create(base + "/health")).timeout(Duration.ofSeconds(15)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
                requireOk(healthResp.statusCode());
                System.out.println("1. GET /health -> Status " + healthResp.statusCode() + ": " + canonical(MAPPER.readTree(healthResp.body())));

                // 2. Synchronous run endpoint
                var runResp = http.send(HttpRequest.newBuilder(URI.create(base + "/run")).timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"prompt\":\"What is 15 * 8?\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
                requireOk(runResp.statusCode());
                JsonNode runData = MAPPER.readTree(runResp.body());
                System.out.println("2. POST /run -> Status " + runResp.statusCode());
                System.out.println("   Output: " + runData.path("content").asText());
                System.out.println("   Trace recorded: " + !runData.path("trace_id").asText("").isEmpty());

                // 3. Server-Sent Events (SSE) streaming endpoint
                var sseResp = http.send(HttpRequest.newBuilder(URI.create(base + "/stream?prompt=Say+hello+in+French"))
                    .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofLines());
                requireOk(sseResp.statusCode());
                String contentType = sseResp.headers().firstValue("content-type").orElse("").split(";")[0];
                System.out.println("3. GET /stream (Server-Sent Events) -> Status " + sseResp.statusCode() + " (" + contentType + ")");
                List<String> events = new ArrayList<>();
                String tokenText = "";
                for (String line : (Iterable<String>) sseResp.body()::iterator) {
                    if (line.startsWith("event:")) {
                        events.add(line.substring("event:".length()).strip());
                    } else if (line.startsWith("data:") && !events.isEmpty() && events.get(events.size() - 1).equals("token")) {
                        tokenText = MAPPER.readTree(line.substring("data:".length())).get("data").asText();
                    }
                }
                System.out.println("   SSE events: " + String.join(", ", events));
                System.out.println("   SSE token data: " + tokenText);
            } finally {
                server.stop();
            }
        }
    }

    private static void requireOk(int status) {
        if (status >= 400) throw new IllegalStateException("HTTP status " + status);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 09: Streaming & HTTP/SSE Server ===");
        demoInProcessStreaming();
        demoNativeHttpServer();
    }
}
