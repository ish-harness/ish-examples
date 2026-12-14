package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.HostModelProvider;
import io.github.ishharness.IshClient;
import io.github.ishharness.ModelResponse;
import io.github.ishharness.ToolCall;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Small helpers shared by the examples: host tools, a scripted host model and canonical JSON output. */
final class Helpers {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private Helpers() {}

    /** Parses JSON text. */
    static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** A host tool the agent's model can call. */
    static IshClient.Tool tool(String name, String description, String parametersJson, IshClient.ToolHandler execute) {
        return new IshClient.Tool(name).description(description).parameters(json(parametersJson)).execute(execute);
    }

    /** One model tool call. */
    static ToolCall call(String id, String name, Object arguments) {
        return ToolCall.builder().id(id).name(name).arguments(arguments).build();
    }

    /** A model turn that calls tools. */
    static ModelResponse calls(ToolCall... calls) {
        return ModelResponse.builder().toolCalls(Arrays.asList(calls)).build();
    }

    /** A final model answer. */
    static ModelResponse reply(String content) {
        return ModelResponse.builder().content(content).build();
    }

    /** A host model that answers from a fixed list of responses, one per model turn. */
    static HostModelProvider scripted(ModelResponse... responses) {
        AtomicInteger next = new AtomicInteger();
        return new HostModelProvider((io.github.ishharness.HostModelHandler) (request, cancellation) -> {
            int index = next.getAndIncrement();
            if (index >= responses.length) throw new IllegalStateException("scripted model has no response for turn " + (index + 1));
            return responses[index];
        });
    }

    /** Finds the shared python/skills directory by walking up from the working directory. */
    static java.nio.file.Path skillsDir() {
        for (java.nio.file.Path dir = java.nio.file.Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            for (String relative : new String[] {"python/skills", "ish-examples/python/skills"}) {
                java.nio.file.Path candidate = dir.resolve(relative);
                if (java.nio.file.Files.isDirectory(candidate)) return candidate;
            }
        }
        throw new IllegalStateException("python/skills not found");
    }

    /** The first n characters of a text. */
    static String preview(String text, int n) {
        return text.length() > n ? text.substring(0, n) : text;
    }

    /** A JSON array of strings, the same text every language prints. */
    static String jsonList(List<String> items) {
        return MAPPER.valueToTree(items).toString();
    }

    /** Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints. */
    static String canonical(Object value) {
        return sort(value instanceof JsonNode node ? node : MAPPER.valueToTree(value)).toString();
    }

    private static JsonNode sort(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.fields().forEachRemaining(e -> sorted.put(e.getKey(), sort(e.getValue())));
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            sorted.forEach(out::set);
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JsonNodeFactory.instance.arrayNode();
            node.forEach(item -> out.add(sort(item)));
            return out;
        }
        if (node.isFloatingPointNumber() && node.asDouble() == Math.floor(node.asDouble()) && Math.abs(node.asDouble()) < 1e15) {
            return JsonNodeFactory.instance.numberNode((long) node.asDouble());
        }
        return node;
    }
}
