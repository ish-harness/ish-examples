package io.github.ishharness.examples;

import io.github.ishharness.HttpServerPolicy;
import io.github.ishharness.IshClient;
import java.nio.file.Path;

public final class Example09_StreamingAndServer {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library)) {
            System.out.println("=== [09] ISH Java HTTP Server Security Policy ===");
            HttpServerPolicy policy = new HttpServerPolicy(ish);
            policy.validateBind("127.0.0.1", true);
            System.out.println("Bind validation for localhost with auth: allowed = true");
        }
    }
}
