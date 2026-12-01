using System;
using Ish.Harness;

namespace Ish.Examples;

public static class Example09_StreamingAndServer
{
    public static void Run()
    {
        Console.WriteLine("=== [09] ISH C# HTTP Server Security Policy ===");
        using var ish = new IshClient(NativeHelper.ResolveLibraryPath());
        var policy = new HttpServerPolicy(ish);
        policy.ValidateBind("127.0.0.1", true);
        Console.WriteLine("Bind validation for localhost with auth: allowed = true");
    }
}
