# Contributing to ISH Examples (`ish-examples`)

Thank you for contributing to **ISH Examples**!

This repository provides clear, minimal, and fully runnable sample applications demonstrating how to build autonomous agents, multi-agent teams, durable workflows, and context offloading using **ISH** across all supported languages.

---

## 1. Repository Structure

Examples are organized by language SDK:
- `python/`: Python examples using `ish` (`IshClient`, typed request objects, async/await, host tools and handlers, `DurableWorkflow`, `MemoryStore`).
- `typescript/`: Node.js / TypeScript examples using `ish-harness`.
- `rust/`: Native Rust examples importing `ish-harness`.
- `go/`: Go examples using the `ish` package.
- `csharp/`: .NET / C# examples.
- `java/`: Java examples using Foreign Function & Memory (FFM) / JNA.

---

## 2. Contribution Guidelines

1. **Self-Contained & Minimal**:
   - Each example should demonstrate one or two core concepts (e.g., tool offloading, Blackboard CAS concurrency, durable workflow retries, subagent scatter-gather).
   - Keep external dependencies to a minimum.
2. **README Instructions**:
   - Every example folder must contain a `README.md` explaining:
     - What the example does.
     - Prerequisites and environment variables (e.g., `OPENAI_API_KEY`, native library path).
     - Exact run command (e.g., `python main.py`, `npm start`, `cargo run`).
3. **Environment & Secrets**:
   - Never commit API keys, secrets, or local environment files (`.env`).
   - Use standard environment variable names: `OPENAI_API_KEY`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`.
4. **Code Quality**:
   - Ensure clean formatting and idiomatic coding conventions for the target language.
   - All examples must run to completion cleanly without unhandled exceptions or memory leaks.

---

## 3. Licensing

All code in this repository is licensed under the **Apache License 2.0**.
