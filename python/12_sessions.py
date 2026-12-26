"""Open and close a stored agent session. A model is needed to prompt it."""
from ish import Agent

session = Agent().start_session(mode="readonly")
try:
    session_id = session.id()  # names the stored session; it differs on every run
    print("Session opened:", "yes" if session_id else "no")
finally:
    session.close()
