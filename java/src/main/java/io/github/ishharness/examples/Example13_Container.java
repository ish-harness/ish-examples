package io.github.ishharness.examples;

import io.github.ishharness.Sandbox;
import io.github.ishharness.SandboxOptions;
import io.github.ishharness.types.ContainerOptions;

public class Example13_Container {
    public static void main(String[] args) {
        // Requires a local Docker or Podman engine.
        var container = new ContainerOptions().withImage("python:3.12-slim");
        try (var sandbox = new Sandbox(new SandboxOptions().withContainer(container))) {
            sandbox.writeFile("note.txt", "Hello from the container.");
            System.out.println(sandbox.readFile("note.txt"));
        }
    }
}
