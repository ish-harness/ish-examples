"""Example 14: save session messages to PostgreSQL automatically.

Set ISH_POSTGRES_URL to a postgres:// connection string. An Agent with a Persistence and a session_id loads the
session's messages before a run and saves the new ones after it; the application writes no save loop.
"""
import os
import time

from ish import Agent, Persistence


def ask(url: str, session_id: str, prompt: str, answer: str) -> list[str]:
    """One run with its own Persistence and Agent, as after a restart; returns the stored roles."""
    persistence = Persistence(path=url)
    try:
        # A scripted host model keeps the example free of model keys.
        agent = Agent(persistence=persistence, session_id=session_id, model_handler=lambda request, chunks: {"content": answer})
        agent.run(prompt)
        return [message.role for message in persistence.session_messages(session_id)]
    finally:
        persistence.close()


def main() -> None:
    url = os.environ.get("ISH_POSTGRES_URL")
    if not url:
        print("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.")
        return
    session_id = f"example-14-{time.time_ns()}"  # a new session for every invocation
    first = ask(url, session_id, "Remember that my name is Ada.", "Noted.")
    print("Saved after the first run:", ", ".join(first))
    second = ask(url, session_id, "What is my name?", "Your name is Ada.")
    print("Saved after the second run:", ", ".join(second))


if __name__ == "__main__":
    main()
