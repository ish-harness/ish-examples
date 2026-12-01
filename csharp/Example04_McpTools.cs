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
        var mcp = new McpProtocol(ish);

        using var idDoc = JsonDocument.Parse("1");
        using var paramsDoc = JsonDocument.Parse("{\"capabilities\":{}}");
        var request = mcp.ClientRequest(idDoc.RootElement, "initialize", paramsDoc.RootElement);
        Console.WriteLine($"MCP Client Request: id={request.GetProperty("id")}, method={request.GetProperty("method")}");

        var toolResult = mcp.CompleteTool(idDoc.RootElement, "Tax calculated: $12.38 (8.25% on $150.00)");
        var text = mcp.ToolText(toolResult.GetProperty("result"));
        Console.WriteLine($"MCP Tool Result Text: {text}");
    }
}
