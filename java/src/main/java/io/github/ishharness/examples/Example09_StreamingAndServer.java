package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ishharness.Agent;
import io.github.ishharness.AgentHttpServer;
import io.github.ishharness.AgentRunRequest;
import io.github.ishharness.HttpAgentAdapter;
import io.github.ishharness.HttpServerOptions;
import io.github.ishharness.IshClient;
import io.github.ishharness.StreamEvent;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Example09_StreamingAndServer {
    private static void demoInProcessStreaming(Agent agent) {
        System.out.println("PART 1: In-Process Real-Time Event Streaming");
        String prompt = "Check current system load and summarize in 2 sentences.";
        System.out.println("User: " + prompt);

        int tokenCount = 0;
        for (StreamEvent event : agent.stream(prompt)) {
            switch (event.eventType()) {
                case "token" -> {
                    System.out.println("   Event: token " + event.data().asText());
                    tokenCount++;
                }
                case "tool_start", "tool_end" -> System.out.println("   Event: " + event.eventType() + " " + event.data().get("name").asText());
                case "done" -> System.out.println("   Event: done");
                default -> { }
            }
        }
        System.out.println("   Streamed " + tokenCount + " token chunks.");
    }

    /** The event as Rust's JSON object, the form an HTTP stream producer yields. */
    private static Map<String, Object> eventNode(StreamEvent event) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("event_type", event.eventType());
        node.put("data", event.data());
        node.put("event_id", event.eventId());
        node.put("sequence", event.sequence());
        node.put("session_id", event.sessionId());
        node.put("tool_call_id", event.toolCallId());
        node.put("trace_id", event.traceId());
        return node;
    }

    private static void demoNativeHttpServer(IshClient ish, Agent agent) throws Exception {
        System.out.println("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)");

        HttpAgentAdapter adapter = new HttpAgentAdapter(
            (prompt, cancellation) -> agent.run(prompt), // run
            (prompt, cancellation) -> { // stream
                List<Map<String, Object>> events = new ArrayList<>();
                for (StreamEvent event : agent.stream(prompt)) events.add(eventNode(event));
                return events;
            },
            null, null, null, null, null, null, null, null, null, null);
        try (AgentHttpServer server = new AgentHttpServer(ish, adapter, HttpServerOptions.builder().host("127.0.0.1").port(0L).build())) {
            long port = server.start().port();
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + port;
            try {
                // 1. Health check
                HttpResponse<String> health = http.send(HttpRequest.newBuilder(URI.create(base + "/health")).build(), HttpResponse.BodyHandlers.ofString());
                System.out.println("1. GET /health -> Status " + health.statusCode() + ": " + canonical(MAPPER.readTree(health.body())));

                // 2. Synchronous run endpoint
                HttpResponse<String> run = http.send(HttpRequest.newBuilder(URI.create(base + "/run"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"prompt\":\"What is 15 * 8?\"}")).build(), HttpResponse.BodyHandlers.ofString());
                JsonNode runData = MAPPER.readTree(run.body());
                System.out.println("2. POST /run -> Status " + run.statusCode());
                System.out.println("   Output: " + runData.get("content").asText());
                System.out.println("   Trace recorded: " + !runData.path("trace_id").asText("").isEmpty());

                // 3. Server-Sent Events (SSE) streaming endpoint
                HttpResponse<String> sse = http.send(HttpRequest.newBuilder(URI.create(base + "/stream?prompt=Say+hello+in+French")).build(), HttpResponse.BodyHandlers.ofString());
                String contentType = sse.headers().firstValue("content-type").orElse("").split(";")[0];
                System.out.println("3. GET /stream (Server-Sent Events) -> Status " + sse.statusCode() + " (" + contentType + ")");
                List<String> events = new ArrayList<>();
                String tokenText = "";
                for (String line : sse.body().split("\n")) {
                    if (line.startsWith("event:")) events.add(line.substring("event:".length()).trim());
                    else if (line.startsWith("data:") && !events.isEmpty() && events.get(events.size() - 1).equals("token"))
                        tokenText = MAPPER.readTree(line.substring("data:".length())).get("data").asText();
                }
                System.out.println("   SSE events: " + String.join(", ", events));
                System.out.println("   SSE token data: " + tokenText);
            } finally {
                server.stop();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        try (IshClient ish = new IshClient(NativeHelper.resolveLibrary(args).toString())) {
            // 1. Custom tool
            IshClient.Tool getSystemLoad = tool("get_system_load", "Check current system CPU and memory load.",
                "{\"type\":\"object\",\"properties\":{}}",
                arguments -> "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42");
            Agent agent = new Agent(ish, new IshClient.AgentRequest(AgentRunRequest.builder().agentName("stream_demo_agent")
                .instructions("You are a real-time system monitoring assistant.").build())
                .modelProvider(scripted(
                    calls(call("call_1", "get_system_load", Map.of())),
                    reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
                    reply("15 * 8 is 120."),
                    reply("Bonjour !")))
                .tools(List.of(getSystemLoad)));

            System.out.println("=== Example 09: Streaming & HTTP/SSE Server ===");
            demoInProcessStreaming(agent);
            demoNativeHttpServer(ish, agent);
        }
    }
}
