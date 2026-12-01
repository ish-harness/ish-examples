package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.Sandbox;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Example07_SandboxedFilesystem {
    public static void main(String[] args) throws IOException {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [07] ISH Java Sandboxed Virtual Filesystem ===");
            Path tempDir = Files.createTempDirectory("ish-java-sandbox-");
            try (Sandbox sandbox = new Sandbox(ish, tempDir.toString())) {
                sandbox.writeFile("appsettings.json", "{\"Logging\": {\"LogLevel\": {\"Default\": \"Information\"}}}");
                String content = sandbox.readFile("appsettings.json", 1, 2000);
                System.out.println("Sandbox written & read: " + content.trim());

                try {
                    sandbox.readFile("../../etc/passwd", 1, 2000);
                    System.out.println("WARNING: Traversal allowed!");
                } catch (Exception ex) {
                    System.out.println("Path traversal safely blocked: " + ex.getMessage().substring(0, Math.min(60, ex.getMessage().length())) + "...");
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
