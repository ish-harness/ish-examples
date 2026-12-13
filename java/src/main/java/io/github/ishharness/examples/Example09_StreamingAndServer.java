package io.github.ishharness.examples;

import io.github.ishharness.HttpServerPolicy;
import io.github.ishharness.IshClient;
import io.github.ishharness.ServerValidateBindRequest;
import java.nio.file.Path;

public final class Example09_StreamingAndServer {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString())) {
            System.out.println("=== [09] ISH Java HTTP Server Security Policy ===");
            HttpServerPolicy policy = new HttpServerPolicy(ish);
            policy.validateBind(ServerValidateBindRequest.builder().host("127.0.0.1").hasAuthToken(true).build());
            System.out.println("Bind validation for localhost with auth: allowed = true");
        }
    }
}
