package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryStore;
import java.nio.file.Path;

public final class Example06_Memory {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library);
             MemoryStore memory = new MemoryStore(ish, "global")) {
            System.out.println("=== [06] ISH Java Scoped MemoryStore & AGENTS.md ===");
            memory.store("db_host", "prod-cluster.internal:5432", "global");
            memory.store("preferred_lang", "Java 25 Panama", "user");

            String dbHost = memory.get("db_host", "global");
            System.out.println("Retrieved memory: global:db_host = '" + dbHost + "'");

            var search = memory.search("cluster", null);
            System.out.println("Search results count: " + search.entries().size());
        }
    }
}
