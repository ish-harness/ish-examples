package io.github.ishharness.examples;

import io.github.ishharness.IshClient;
import io.github.ishharness.MemoryCreateRequest;
import io.github.ishharness.MemoryGetRequest;
import io.github.ishharness.MemorySearchRequest;
import io.github.ishharness.MemoryStore;
import io.github.ishharness.MemoryStoreRequest;
import java.nio.file.Path;

public final class Example06_Memory {
    public static void main(String[] args) {
        Path library = NativeHelper.resolveLibrary(args);
        try (IshClient ish = new IshClient(library.toString());
             MemoryStore memory = new MemoryStore(ish, MemoryCreateRequest.builder().defaultScope("global").build(), null)) {
            System.out.println("=== [06] ISH Java Scoped MemoryStore & AGENTS.md ===");
            memory.store(MemoryStoreRequest.builder().key("db_host").content("prod-cluster.internal:5432").scope("global").build());
            memory.store(MemoryStoreRequest.builder().key("preferred_lang").content("Java 25 Panama").scope("user").build());

            String dbHost = memory.get(MemoryGetRequest.builder().key("db_host").scope("global").build());
            System.out.println("Retrieved memory: global:db_host = '" + dbHost + "'");

            var search = memory.search(MemorySearchRequest.builder().query("cluster").build());
            System.out.println("Search results count: " + search.results().size());
        }
    }
}
