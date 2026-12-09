using System;
using System.Text.Json;
using Ish.Harness;

namespace Ish.Examples;

public static class Example04_McpTools
{
    public static void Run()
    {
        Console.WriteLine("=== [04] ISH C# Model Context Protocol (MCP) Serialization ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var request = ish.McpClientRequest(new McpClientRequestRequest
        {
            Id = 1, Method = "initialize", Params = new { capabilities = new { } },
        });
        Console.WriteLine($"MCP Client Request: id={request.Id}, method={request.Method}");

        var toolResult = ish.McpServerCompleteTool(new McpServerCompleteToolRequest
        {
            Id = 1, Text = "Tax calculated: $12.38 (8.25% on $150.00)",
        });
        // McpServerCompleteToolResponse declares no members; the JSON-RPC envelope is in Extra.
        var text = ish.McpClientToolText(new McpClientToolTextRequest { Result = toolResult.Extra!["result"] }).Text;
        Console.WriteLine($"MCP Tool Result Text: {text}");
    }
}
