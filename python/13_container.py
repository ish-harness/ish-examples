"""Read and write inside a local container. Requires Docker or Podman."""
from ish import Sandbox

sandbox = Sandbox(container={"image": "python:3.12-slim"})
try:
    sandbox.write_file("note.txt", "Hello from the container.")
    print(sandbox.read_file("note.txt"))
finally:
    sandbox.close()
