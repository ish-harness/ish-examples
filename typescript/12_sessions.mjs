import { Agent } from "ish-harness";

const session = new Agent().startSession({ mode: "readonly" });
try {
  const sessionId = session.id(); // names the stored session; it differs on every run
  console.log("Session opened:", sessionId ? "yes" : "no");
} finally {
  session.close();
}
