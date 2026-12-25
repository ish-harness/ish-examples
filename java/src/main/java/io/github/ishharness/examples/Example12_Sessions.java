package io.github.ishharness.examples;

import io.github.ishharness.Agent;
import io.github.ishharness.types.AgentSessionOptions;
import io.github.ishharness.types.SessionMode;
import io.github.ishharness.types.SessionStartRequest;

public class Example12_Sessions {
    public static void main(String[] args) {
        var options = new AgentSessionOptions().withMode(SessionMode.READONLY);
        try (var session = new Agent().startSession(new SessionStartRequest().withOptions(options))) {
            System.out.println("Session: " + session.id());
        }
    }
}
