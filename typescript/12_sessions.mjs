import { Agent } from "ish-harness";

const session = new Agent().startSession({ mode: "readonly" });
try {
  console.log("Session:", session.id());
} finally {
  session.close();
}
