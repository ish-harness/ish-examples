import { Sandbox } from "ish-harness";

// Requires a local Docker or Podman engine.
const sandbox = new Sandbox({ container: { image: "python:3.12-slim" } });
try {
  sandbox.writeFile("note.txt", "Hello from the container.");
  console.log(sandbox.readFile("note.txt"));
} finally {
  sandbox.close();
}
