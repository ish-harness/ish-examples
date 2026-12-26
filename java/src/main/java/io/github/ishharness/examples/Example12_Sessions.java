package io.github.ishharness.examples;

import io.github.ishharness.Agent;
import io.github.ishharness.types.AgentSessionOptions;
import io.github.ishharness.types.SessionMode;
import io.github.ishharness.types.SessionStartRequest;

public class Example12_Sessions {
    public static void main(String[] args) {
        var options = new AgentSessionOptions().withMode(SessionMode.READONLY);
        try (var session = new Agent().startSession(new SessionStartRequest().withOptions(options))) {
            var sessionId = session.id(); // names the stored session; it differs on every run
            System.out.println("Session opened: " + (sessionId == null || sessionId.isEmpty() ? "no" : "yes"));
        }
    }
}
