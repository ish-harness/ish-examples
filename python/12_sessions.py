"""Open and close a stored agent session. A model is needed to prompt it."""
from ish import Agent

session = Agent().start_session(mode="readonly")
try:
    print("Session:", session.id())
finally:
    session.close()
