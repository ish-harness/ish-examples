package io.github.ishharness.examples;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class NativeHelper {
    private NativeHelper() {}

    private static String sharedLibraryName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return "ish_core.dll";
        if (os.contains("mac") || os.contains("darwin")) return "libish_core.dylib";
        return "libish_core.so";
    }

    public static Path resolveLibrary(String[] args) {
        if (args != null && args.length > 0 && args[0] != null && !args[0].isBlank()) {
            return Path.of(args[0]);
        }
        for (String varName : new String[] {"ISH_CORE_LIBRARY", "ISH_NATIVE_LIBRARY"}) {
            String env = System.getenv(varName);
            if (env != null && !env.isBlank()) {
                return Path.of(env);
            }
        }
        String lib = sharedLibraryName();
        Path here = Path.of("").toAbsolutePath();
        for (String relative : new String[] {
            "target/release/" + lib,
            "ish-harness/target/release/" + lib,
            "../ish-harness/target/release/" + lib,
            "../../ish-harness/target/release/" + lib,
            "../../target/release/" + lib
        }) {
            Path candidate = here.resolve(relative).normalize();
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
            "Unable to locate " + lib + ". Build ish-core in release mode or set ISH_CORE_LIBRARY / -Dish.lib=...");
    }
}
