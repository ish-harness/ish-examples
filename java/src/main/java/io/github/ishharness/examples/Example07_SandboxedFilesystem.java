package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.Sandbox;
import io.github.ishharness.SandboxCreateRequest;
import io.github.ishharness.SandboxReadFileRequest;
import io.github.ishharness.SandboxWriteFileRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Example07_SandboxedFilesystem {
    public static void main(String[] args) throws IOException {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString())) {
            System.out.println("=== [07] ISH Java Sandboxed Virtual Filesystem ===");
            Path tempDir = Files.createTempDirectory("ish-java-sandbox-");
            try (Sandbox sandbox = new Sandbox(ish, SandboxCreateRequest.builder().rootDir(tempDir.toString()).build())) {
                sandbox.writeFile(SandboxWriteFileRequest.builder().path("appsettings.json").content("{\"Logging\": {\"LogLevel\": {\"Default\": \"Information\"}}}").build());
                String content = sandbox.readFile(SandboxReadFileRequest.builder().path("appsettings.json").offset(1L).limit(2000L).build());
                System.out.println("Sandbox written & read: " + content.trim());

                try {
                    sandbox.readFile(SandboxReadFileRequest.builder().path("../../etc/passwd").offset(1L).limit(2000L).build());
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
