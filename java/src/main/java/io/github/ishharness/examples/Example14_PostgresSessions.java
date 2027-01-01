package io.github.ishharness.examples;

import static io.github.ishharness.examples.Helpers.reply;
import static io.github.ishharness.examples.Helpers.scripted;

import io.github.ishharness.Agent;
import io.github.ishharness.Persistence;
import io.github.ishharness.PersistenceOptions;
import java.util.stream.Collectors;

/**
 * Example 14: save session messages to PostgreSQL automatically. Set ISH_POSTGRES_URL to a postgres:// connection
 * string. An {@link Agent} with a {@link Persistence} and a session id loads the session's messages before a run and
 * saves the new ones after it; the application writes no save loop.
 */
public class Example14_PostgresSessions {
    /** One run with its own Persistence and Agent, as after a restart; returns the stored roles. */
    private static String ask(String url, String sessionId, String prompt, String answer) {
        try (var persistence = new Persistence(new PersistenceOptions().withPath(url))) {
            // A scripted host model keeps the example free of model keys.
            var model = scripted(reply(answer));
            var agent = new Agent()
                .withPersistence(persistence)
                .withSessionId(sessionId)
                .withModelHandler(model::answer);
            agent.run(prompt);
            return persistence.sessionMessages(sessionId).stream()
                .map(message -> message.getRole())
                .collect(Collectors.joining(", "));
        }
    }

    public static void main(String[] args) {
        var url = System.getenv("ISH_POSTGRES_URL");
        if (url == null || url.isEmpty()) {
            System.out.println("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.");
            return;
        }
        var sessionId = "example-14-" + System.currentTimeMillis(); // a new session for every invocation
        System.out.println("Saved after the first run: " + ask(url, sessionId, "Remember that my name is Ada.", "Noted."));
        System.out.println("Saved after the second run: " + ask(url, sessionId, "What is my name?", "Your name is Ada."));
    }
}
