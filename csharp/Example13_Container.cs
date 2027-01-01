using System;
using System.Threading.Tasks;
using Ish.Harness;
using Ish.Harness.Types;

namespace Ish.Examples;

public static class Example13_Container
{
    public static Task RunAsync()
    {
        // Requires a local Docker or Podman engine.
        using var sandbox = new Sandbox(container: new ContainerOptions { Image = "python:3.12-slim" });
        sandbox.WriteFile("note.txt", "Hello from the container.");
        Console.WriteLine(sandbox.ReadFile("note.txt"));
        return Task.CompletedTask;
    }
}
