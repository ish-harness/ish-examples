using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Ish.Harness;

namespace Ish.Examples;

/// <summary>Small helpers shared by the examples: host tools, a scripted host model and canonical JSON output.</summary>
public static class Helpers
{
    /// <summary>A host tool the agent's model can call: the descriptor tells the model what it is, the handler runs it.</summary>
    public static HostTool MakeTool(string name, string description, object parameters, Func<JsonElement, object?> execute, bool requiresApproval = false) => new()
    {
        Descriptor = new ToolDescriptor
        {
            Name = name,
            Description = description,
            Parameters = JsonSerializer.SerializeToElement(parameters).Deserialize<Dictionary<string, JsonElement>>(),
            RequiresApproval = requiresApproval ? true : null,
        },
        Handler = ToolHandler.Blocking((_, arguments, _) => JsonSerializer.SerializeToElement(execute(arguments))),
    };

    /// <summary>A host subagent: the handler receives the task arguments (prompt, ...) and returns its answer.</summary>
    public static HostSubagent MakeSubagent(string name, string description, Func<JsonElement, object?> execute) => new()
    {
        Descriptor = new HostSubagentDescriptor { Name = name, Description = description },
        Handler = ToolHandler.Blocking((_, arguments, _) => JsonSerializer.SerializeToElement(execute(arguments))),
    };

    /// <summary>One model tool call.</summary>
    public static ToolCall Call(string name, object arguments) => new() { Name = name, Arguments = JsonSerializer.SerializeToElement(arguments) };

    /// <summary>A model turn that calls tools.</summary>
    public static ModelResponse Calls(params ToolCall[] calls) => new() { ToolCalls = calls };

    /// <summary>A final model answer.</summary>
    public static ModelResponse Reply(string content) => new() { Content = content };

    /// <summary>A host model that answers from a fixed list of responses, one per model turn.</summary>
    public static ModelHandler Scripted(params ModelResponse[] responses)
    {
        var next = 0;
        return ModelHandler.Blocking((_, _, _) =>
        {
            var index = Interlocked.Increment(ref next) - 1;
            if (index >= responses.Length) throw new InvalidOperationException($"scripted model has no response for turn {index + 1}");
            return responses[index];
        });
    }

    /// <summary>Tool descriptors returned by `agent_tools` operations, as the request's typed descriptors.</summary>
    public static IReadOnlyList<ToolDescriptor> Descriptors<T>(IEnumerable<T> tools) =>
        JsonSerializer.Deserialize<List<ToolDescriptor>>(JsonSerializer.Serialize(tools))!;

    /// <summary>Finds the shared python/skills directory by walking up from the working and the output directory.</summary>
    public static string SkillsDir()
    {
        foreach (var start in new[] { Directory.GetCurrentDirectory(), AppContext.BaseDirectory })
        {
            for (var dir = new DirectoryInfo(start); dir is not null; dir = dir.Parent)
            {
                foreach (var relative in new[] { "python/skills", "ish-examples/python/skills" })
                {
                    var candidate = Path.Combine(dir.FullName, relative);
                    if (Directory.Exists(candidate)) return candidate;
                }
            }
        }
        throw new DirectoryNotFoundException("python/skills not found");
    }

    /// <summary>The first n characters of a text.</summary>
    public static string Preview(string text, int n) => text.Length > n ? text[..n] : text;

    /// <summary>A JSON array of strings, the same text every language prints.</summary>
    public static string JsonList(IEnumerable<string> items) => JsonSerializer.Serialize(items, new JsonSerializerOptions { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping });

    /// <summary>Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints.</summary>
    public static string Canonical(object? value)
    {
        var node = value is JsonNode n ? n : JsonSerializer.SerializeToNode(value);
        return Sort(node)?.ToJsonString() ?? "null";
    }

    private static JsonNode? Sort(JsonNode? node)
    {
        switch (node)
        {
            case JsonObject obj:
                var sorted = new JsonObject();
                foreach (var pair in obj.OrderBy(p => p.Key, StringComparer.Ordinal)) sorted[pair.Key] = Sort(pair.Value?.DeepClone());
                return sorted;
            case JsonArray arr:
                var items = new JsonArray();
                foreach (var item in arr) items.Add(Sort(item?.DeepClone()));
                return items;
            case JsonValue v when v.TryGetValue<double>(out var d) && !v.TryGetValue<string>(out _) && d == Math.Floor(d) && Math.Abs(d) < 1e15:
                return JsonValue.Create((long)d);
            default:
                return node?.DeepClone();
        }
    }
}
