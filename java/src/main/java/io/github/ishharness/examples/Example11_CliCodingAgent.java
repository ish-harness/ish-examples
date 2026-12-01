package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.Sandbox;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Example11_CliCodingAgent {
    public static void main(String[] args) throws IOException {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [11] ISH Java Sandboxed Workspace Editing ===");
            Path tempDir = Files.createTempDirectory("ish-java-code-");
            try {
                Files.writeString(tempDir.resolve("AGENTS.md"), "# Coding Guidelines\nAlways verify bug fixes.\n");
                Files.writeString(tempDir.resolve("MathUtils.java"), "public class MathUtils { public static int add(int a, int b) { return a - b; } }\n");

                try (Sandbox sandbox = new Sandbox(ish, tempDir.toString())) {
                    System.out.println("Workspace AGENTS.md:\n" + sandbox.readFile("AGENTS.md", 1, 2000).trim());
                    System.out.println("Original code:\n" + sandbox.readFile("MathUtils.java", 1, 2000).trim());
                    sandbox.editFile("MathUtils.java", "return a - b;", "return a + b;");
                    System.out.println("Patched code:\n" + sandbox.readFile("MathUtils.java", 1, 2000).trim());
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
