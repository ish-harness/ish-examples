package io.github.ishharness.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.ishharness.ModelChunks;
import io.github.ishharness.types.HostModelRequest;
import io.github.ishharness.types.ModelResponse;
import io.github.ishharness.types.ToolCall;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Small helpers shared by the examples: a scripted host model, JSON values and canonical JSON output. */
final class Helpers {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private Helpers() {}

    /** Converts a value to a JSON node (of the node type the caller expects). */
    static <T extends JsonNode> T node(Object value) {
        return MAPPER.valueToTree(value);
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
    static Script scripted(ModelResponse... responses) {
        return new Script(responses);
    }

    /** The scripted host model: pass {@code script::answer} as an agent's model handler. */
    static final class Script {
        private final ModelResponse[] responses;
        private final AtomicInteger next = new AtomicInteger();

        private Script(ModelResponse[] responses) {
            this.responses = responses;
        }

        ModelResponse answer(HostModelRequest request, ModelChunks chunks) {
            return responses[next.getAndIncrement()];
        }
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
