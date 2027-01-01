/**
 * Example 14: save session messages to PostgreSQL automatically.
 *
 * Set ISH_POSTGRES_URL to a postgres:// connection string. An Agent with a Persistence and a session_id loads the
 * session's messages before a run and saves the new ones after it; the application writes no save loop.
 */
import { Agent, Persistence } from "ish-harness";

/** One run with its own Persistence and Agent, as after a restart; returns the stored roles. */
async function ask(url, sessionId, prompt, answer) {
  const persistence = new Persistence({ path: url });
  try {
    // A scripted host model keeps the example free of model keys.
    const agent = new Agent({ persistence, session_id: sessionId, async_model_handler: async () => ({ content: answer }) });
    await agent.runAsync(prompt);
    const messages = await persistence.sessionMessagesAsync(sessionId);
    return messages.map((message) => message.role);
  } finally {
    await persistence.closeAsync();
  }
}

async function main() {
  const url = process.env.ISH_POSTGRES_URL;
  if (!url) {
    console.log("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.");
    return;
  }
  const sessionId = `example-14-${Date.now()}`; // a new session for every invocation
  const first = await ask(url, sessionId, "Remember that my name is Ada.", "Noted.");
  console.log(`Saved after the first run: ${first.join(", ")}`);
  const second = await ask(url, sessionId, "What is my name?", "Your name is Ada.");
  console.log(`Saved after the second run: ${second.join(", ")}`);
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
