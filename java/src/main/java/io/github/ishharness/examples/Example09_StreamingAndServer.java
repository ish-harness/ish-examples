package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import io.github.ishharness.AgentHandlers;
import io.github.ishharness.AgentHttpServer;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.AgentStream;
import io.github.ishharness.ClientOptions;
import io.github.ishharness.HostTool;
import io.github.ishharness.HttpServerOpenRequest;
import io.github.ishharness.HttpServerOpenRequestHandlersItem;
import io.github.ishharness.HttpServerOptions;
import io.github.ishharness.HttpServerStartRequest;
import io.github.ishharness.HttpServerStopRequest;
import io.github.ishharness.IshClient;
import io.github.ishharness.ToolDescriptor;
import io.github.ishharness.ToolHandler;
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
 *   <li>In-process real-time token and tool event streaming through an AgentStream
 *   <li>Native HTTP &amp; SSE API server (AgentHttpServer over the Rust HTTP server)
 *   <li>Making client requests to GET /health, POST /run, and GET /stream (SSE)
 *   <li>A scripted host model, so it runs offline
 * </ul>
 */
public final class Example09_StreamingAndServer {
    // 1. Custom tool (a stream and the HTTP server call blocking handlers)
    private static final HostTool SYSTEM_LOAD_TOOL = new HostTool(
        new ToolDescriptor()
            .withName("get_system_load")
            .withDescription("Check current system CPU and memory load.")
            .withParameters(object("{\"type\": \"object\", \"properties\": {}}")),
        ToolHandler.blocking((name, arguments, cancel) ->
            text("CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42")));

    private static final AgentHandlers HANDLERS = new AgentHandlers()
        .withTools(List.of(SYSTEM_LOAD_TOOL))
        .withModel(scripted(
            calls(call("get_system_load", Map.of())),
            reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
            reply("15 * 8 is 120."),
            reply("Bonjour !")));

    private static AgentRunRequest agentRequest(String prompt) {
        return new AgentRunRequest()
            .withAgentName("stream_demo_agent")
            .withSystemPrompt("You are a real-time system monitoring assistant.")
            .withUserPrompt(prompt);
    }

    private static void demoInProcessStreaming(IshClient client) {
        System.out.println("PART 1: In-Process Real-Time Event Streaming");

        String prompt = "Check current system load and summarize in 2 sentences.";
        System.out.println("User: " + prompt);

        int tokenCount = 0;
        try (AgentStream stream = client.agentStream(agentRequest(prompt), HANDLERS, null)) {
            for (Map<String, JsonNode> event : stream) {
                String type = event.get("event_type").asText();
                if (type.equals("token")) {
                    System.out.println("   Event: token " + event.get("data").asText());
                    tokenCount++;
                } else if (type.equals("tool_start") || type.equals("tool_end")) {
                    System.out.println("   Event: " + type + " " + event.get("data").path("name").asText());
                } else if (type.equals("done")) {
                    System.out.println("   Event: done");
                }
            }
        }
        System.out.println("   Streamed " + tokenCount + " token chunks.");
    }

    private static void demoNativeHttpServer(IshClient client) throws Exception {
        System.out.println("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

        Map<String, AgentStream> streams = new ConcurrentHashMap<>();

        // The server calls these handlers: run answers POST /run, stream/stream_next/stream_close
        // feed GET /stream one event at a time.
        ToolHandler run = ToolHandler.blocking((name, arguments, cancel) -> {
            var result = client.agentRun(agentRequest(arguments.get("prompt").asText()), HANDLERS, null);
            return node(Map.of("content", result.content(), "trace_id", result.traceId()));
        });
        ToolHandler streamOpen = ToolHandler.blocking((name, arguments, cancel) -> {
            streams.put(arguments.get("request_id").asText(),
                client.agentStream(agentRequest(arguments.get("prompt").asText()), HANDLERS, null));
            return NullNode.instance;
        });
        ToolHandler streamNext = ToolHandler.blocking((name, arguments, cancel) -> {
            var event = streams.get(arguments.get("request_id").asText()).next();
            List<Object> events = new ArrayList<>();
            event.ifPresent(events::add);
            return node(Map.of("events", events, "done", event.isEmpty()));
        });
        ToolHandler streamClose = ToolHandler.blocking((name, arguments, cancel) -> {
            streams.remove(arguments.get("request_id").asText()).close();
            return NullNode.instance;
        });

        try (AgentHttpServer server = client.openHttpServer(
            new HttpServerOpenRequest()
                .withHandlers(List.of(HttpServerOpenRequestHandlersItem.RUN, HttpServerOpenRequestHandlersItem.STREAM))
                .withOptions(new HttpServerOptions().withHost("127.0.0.1").withPort(0L)),
            Map.of("run", run, "stream", streamOpen, "stream_next", streamNext, "stream_close", streamClose))) {
            long port = server.start(new HttpServerStartRequest()).port().orElseThrow();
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
                server.stop(new HttpServerStopRequest());
            }
        }
    }

    private static void requireOk(int status) {
        if (status >= 400) throw new IllegalStateException("HTTP status " + status);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Example 09: Streaming & HTTP/SSE Server ===");
        try (IshClient client = IshClient.open(new ClientOptions())) {
            demoInProcessStreaming(client);
            demoNativeHttpServer(client);
        }
    }
}
