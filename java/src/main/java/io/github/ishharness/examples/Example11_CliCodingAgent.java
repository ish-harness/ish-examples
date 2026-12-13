package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.Sandbox;
import io.github.ishharness.SandboxCreateRequest;
import io.github.ishharness.SandboxEditFileRequest;
import io.github.ishharness.SandboxReadFileRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Example11_CliCodingAgent {
    public static void main(String[] args) throws IOException {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString())) {
            System.out.println("=== [11] ISH Java Sandboxed Workspace Editing ===");
            Path tempDir = Files.createTempDirectory("ish-java-code-");
            try {
                Files.writeString(tempDir.resolve("AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
                Files.writeString(tempDir.resolve("MathUtils.java"), "public class MathUtils { public static int add(int a, int b) { return a - b; } }\n");

                try (Sandbox sandbox = new Sandbox(ish, SandboxCreateRequest.builder().rootDir(tempDir.toString()).build())) {
                    System.out.println("Workspace AGENTS.md:\n" + sandbox.readFile(SandboxReadFileRequest.builder().path("AGENTS.md").offset(1L).limit(2000L).build()).trim());
                    System.out.println("Original code:\n" + sandbox.readFile(SandboxReadFileRequest.builder().path("MathUtils.java").offset(1L).limit(2000L).build()).trim());
                    sandbox.editFile(SandboxEditFileRequest.builder().path("MathUtils.java").target("return a - b;").replacement("return a + b;").build());
                    System.out.println("Patched code:\n" + sandbox.readFile(SandboxReadFileRequest.builder().path("MathUtils.java").offset(1L).limit(2000L).build()).trim());
                }
            } finally {
                deleteRecursively(tempDir);
            }
        }
    }

    private static void deleteRecursively(Path root) {
        try (var stream = Files.walk(root)) {
            stream.sorted(java.util.Comparator.reverseOrder())
                    .map(Path::toFile)
                    .forEach(java.io.File::delete);
        } catch (IOException ignored) {}
    }
}
