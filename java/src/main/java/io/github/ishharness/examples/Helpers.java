package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.ModelHandler;
import io.github.ishharness.ModelResponse;
import io.github.ishharness.ToolCall;
import io.github.ishharness.ToolDescriptor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Small helpers shared by the examples: JSON schemas, a scripted host model and canonical JSON output. */
final class Helpers {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private Helpers() {}

    /** Parses JSON text, for the JSON-schema members of descriptors. */
    static JsonNode object(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** A tool descriptor from a name, a description and a JSON-schema text. */
    static ToolDescriptor descriptor(String name, String description, String schema) {
        return new ToolDescriptor().withName(name).withDescription(description).withParameters(object(schema));
    }

    /** Converts a value to a JSON node. */
    static JsonNode node(Object value) {
        return MAPPER.valueToTree(value);
    }

    /** A tool result that is plain text. */
    static JsonNode text(String value) {
        return JsonNodeFactory.instance.textNode(value);
    }

    /** One model tool call. */
    static ToolCall call(String id, String name, Object arguments) {
        return new ToolCall().withId(id).withName(name).withArguments(node(arguments));
    }

    /** A model turn that calls tools. */
    static ModelResponse calls(ToolCall... calls) {
        return new ModelResponse().withToolCalls(Arrays.asList(calls));
    }

    /** A final model answer. */
    static ModelResponse reply(String content) {
        return new ModelResponse().withContent(content);
    }

    /** A host model that answers from a fixed list of responses, one per model turn. */
    static ModelHandler scripted(ModelResponse... responses) {
        AtomicInteger next = new AtomicInteger();
        return ModelHandler.blocking((request, chunks, cancel) -> responses[next.getAndIncrement()]);
    }

    /** Joins the non-empty parts with a blank line. */
    static String joinParts(String... parts) {
        return Arrays.stream(parts).filter(part -> part != null && !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }

    /** Finds the shared python/skills directory by walking up from the working directory. */
    static Path skillsDir() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            for (String relative : new String[] {"python/skills", "ish-examples/python/skills"}) {
                Path candidate = dir.resolve(relative);
                if (Files.isDirectory(candidate)) return candidate;
            }
        }
        throw new IllegalStateException("python/skills not found");
    }

    /** Removes a directory tree, the cleanup of a temporary workspace. */
    static void deleteTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** The first n characters of a text. */
    static String preview(String text, int n) {
        return text.length() > n ? text.substring(0, n) : text;
    }

    /** Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints. */
    static String canonical(Object value) {
        return sort(node(value)).toString();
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
