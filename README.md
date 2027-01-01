# ISH Examples

Standalone, runnable examples for **ISH (Isolated State Harness)** in all six supported languages: Rust, Python, TypeScript, Go, C#, and Java.

ISH is a Rust-powered runtime for tool-using AI agents and durable workflows. Every SDK calls the same Rust runtime through Rust APIs or the versioned C ABI. These examples use only each SDK's public API.

## Links

- [ISH documentation](https://ish-harness.github.io/)
- [ish-harness](https://github.com/ish-harness/ish-harness): the runtime and SDKs
- [`ish code`](https://github.com/ish-harness/ish-harness): the CLI coding agent, part of the `ish` binary in ish-harness
- [ish-benchmarks](https://github.com/ish-harness/ish-benchmarks): benchmark methods and results

---

## Example coverage

Each language has one standalone example per topic. Every example number does the same thing in all six languages, with the same APIs and the same printed output, so the output of any language can be compared line by line with another. Models are replaced by a scripted host model provider (or a local stub), so every example runs offline and deterministically. Example 14 is the one that needs a server of your own, a PostgreSQL database, and skips itself without one.

| # | Topic | Python | TypeScript |
| :--- | :--- | :--- | :--- |
| 01 | Quickstart & context | `01_quickstart.py` | `01_quickstart.mjs` |
| 02 | Durable workflows | `02_workflows.py` | `02_workflows.mjs` |
| 03 | Progressive skills | `03_skills.py` | `03_skills.mjs` |
| 04 | Model Context Protocol (MCP) | `04_mcp_tools.py` | `04_mcp_tools.mjs` |
| 05 | Subagent task preparation | `05_subagents.py` | `05_subagents.mjs` |
| 06 | Scoped memory & AGENTS.md | `06_memory.py` | `06_memory.mjs` |
| 07 | Sandboxed virtual filesystem | `07_sandboxed_filesystem.py` | `07_sandboxed_filesystem.mjs` |
| 08 | Interactive approval gates | `08_approval_gates.py` | `08_approval_gates.mjs` |
| 09 | Streaming & server policy | `09_streaming_and_server.py` | `09_streaming_and_server.mjs` |
| 10 | Lifecycle callbacks, guardrails & metrics | `10_interceptors_and_guardrails.py` | `10_interceptors_and_guardrails.mjs` |
| 11 | Sandboxed workspace editing | `11_cli_coding_agent.py` | `11_cli_coding_agent.mjs` |
| 12 | Stored sessions | `12_sessions.py` | `12_sessions.mjs` |
| 13 | Local container sandbox | `13_container.py` | `13_container.mjs` |
| 14 | Session messages in PostgreSQL | `14_postgres_sessions.py` | `14_postgres_sessions.mjs` |

The other languages use the same numbering and file name pattern:

| Language | Folder | File name pattern |
| :--- | :--- | :--- |
| Rust | `rust/src/examples/` | `example02_workflows.rs` |
| Go | `go/` | `example02_workflows.go` |
| C# | `csharp/` | `Example02_Workflows.cs` |
| Java | `java/src/main/java/io/github/ishharness/examples/` | `Example02_Workflows.java` |

### Notes on specific examples

- **All examples** build plain values and call them: no client is opened. An `Agent` is built from its members (plain-function `Tool`s, `Subagent`s and objects such as `Memory` or `Sandbox`) and called with `agent.run(prompt)`; every call has a blocking form and an async form in every SDK.
- **Handles are built when constructed.** `Memory`, `Sandbox`, `Persistence`, `Graph`, `Workflow`, `McpClient`, `HttpServer` and the other handles run their Rust creator in the constructor, which raises the Rust error on a bad option. Required members are positional, optional ones are options: Python `Memory(**options)`, TypeScript `new Memory(options)`, C# `new Memory(...)`, Go `ish.NewMemory(ish.MemoryOptions{})`, Rust `Memory::new(MemoryOptions::new())?`, Java `new Memory(new MemoryOptions())`.
- **01, 03, 04, 05, 06, 07, 08, 09, 10, 11** run real agents against a scripted host model (`model_handler` on the `Agent`); the scripted replies make the tool calls, so no model or key is needed.
- **02 (workflows)** runs replayable durable steps, then a workflow graph with parallel branches, a bounded map and a condition loop evaluated in Rust, kept in an in-memory workflow. The second run reuses the workflow ID and completed callbacks do not run again.
- **04 (MCP)** registers two tools on an `McpServer`, serves it over a local HTTP endpoint (the example's own HTTP loop passes each JSON-RPC body to `McpServer.handle`), lists the tools through an `McpClient` and lets an agent call one.
- **05 (subagents)** registers a host subagent with an explicit name and description; its function runs a separate agent.
- **07 (sandbox)** uses `Sandbox` and `Permissions`. Step 9 evaluates an expression with `CodeEvaluator`.
- **09 (streaming & server)** streams events in process, then serves `/health`, `/run` and `/stream` (SSE) over local HTTP with `HttpServer`. Streams and the server call blocking handlers.

---

## Requirements

| Language | Version | Package |
| :--- | :--- | :--- |
| Python | 3.11+ | `ish-harness` 0.2.3 (PyPI) |
| TypeScript | Node.js 22+ | `ish-harness` 0.2.3 (npm) |
| Rust | 1.97+ | `ish-harness` 0.2.3 (crates.io) |
| Go | 1.26+ | `github.com/ish-harness/ish-harness/sdks/go` v0.2.3 |
| C# | .NET 10+ | `Ish.Harness` 0.2.3 (NuGet) |
| Java | JDK 25+ | `io.github.ish-harness:ish-harness` 0.2.3 (Maven Central) |

### Model provider keys

None are needed. Every example runs offline against a scripted host model or a local stub.

---

## Native library

Every SDK calls the shared Rust core (`libish_core`, C ABI 7.0). The Python wheels, the npm package, the NuGet package and the Java jar bundle it, the Go module loads it from per-platform modules (`sdks/go/native/<platform>`, pulled in by `go mod tidy`), and the Rust crate links the core directly and loads no library. No example needs `ISH_NATIVE_LIBRARY`.

---

## Python (`python/`)

Install from PyPI. Example 09 also needs `httpx` for its HTTP client calls.

```bash
pip install ish-harness==0.2.3 httpx
python python/02_workflows.py
```

All Python examples:

```bash
python python/01_quickstart.py
python python/02_workflows.py
python python/03_skills.py
python python/04_mcp_tools.py
python python/05_subagents.py
python python/06_memory.py
python python/07_sandboxed_filesystem.py
python python/08_approval_gates.py
python python/09_streaming_and_server.py
python python/10_interceptors_and_guardrails.py
python python/11_cli_coding_agent.py
python python/12_sessions.py
python python/13_container.py  # requires Docker or Podman
python python/14_postgres_sessions.py  # needs ISH_POSTGRES_URL
```

---

## TypeScript (`typescript/`)

Install `ish-harness` 0.2.3 from npm, then run each example with Node.js 22+:

```bash
(cd typescript && npm install)
node typescript/01_quickstart.mjs
node typescript/02_workflows.mjs
node typescript/03_skills.mjs
node typescript/04_mcp_tools.mjs
node typescript/05_subagents.mjs
node typescript/06_memory.mjs
node typescript/07_sandboxed_filesystem.mjs
node typescript/08_approval_gates.mjs
node typescript/09_streaming_and_server.mjs
node typescript/10_interceptors_and_guardrails.mjs
node typescript/11_cli_coding_agent.mjs
node typescript/12_sessions.mjs
node typescript/13_container.mjs  # requires Docker or Podman
node typescript/14_postgres_sessions.mjs  # needs ISH_POSTGRES_URL
```

---

## C# (`csharp/`)

Pass an example name such as `02_workflows`, or `all`:

```bash
dotnet run --project csharp/IshExamples.csproj -- 02_workflows
dotnet run --project csharp/IshExamples.csproj -- all
```

---

## Java (`java/`)

The Java SDK uses the Foreign Function & Memory (FFM) API, so no JNI is involved. Run one example by its execution ID, or all of them:

```bash
export MAVEN_OPTS="--enable-native-access=ALL-UNNAMED"

mvn -f java/pom.xml compile exec:java@02_workflows
mvn -f java/pom.xml compile exec:java
```

---

## Rust (`rust/`)

Uses the `ish-harness` crate (the generated Rust SDK; the `ish` command-line tool is the separate `ish-cli` crate):

```bash
cargo run --manifest-path rust/Cargo.toml -- 02_workflows
cargo run --manifest-path rust/Cargo.toml -- all
```

---

## Go (`go/`)

The Go module resolves the native library through its per-platform modules, so no environment variable is needed.

```bash
(cd go && go run . 02_workflows)
(cd go && go run . all)
```

---

## Control plane

Every SDK can start the optional ISH control plane (an HTTP/SSE service) in-process through `ControlPlaneServer`. Port 0 binds a free port; the admin API key needs at least 32 characters, and Rust generates one when none is given.

See the [ish-harness README](https://github.com/ish-harness/ish-harness#control-plane-ish-server) for a snippet in each language.


## Sessions and containers

Example 12 opens and closes a stored session without calling a model. Example 13 writes and reads
a file in a local container. It requires Docker or Podman and may download `python:3.12-slim`.
Example 12 uses read-only mode. Network access inside the container is off by default. ish provides no cloud service.
The sandbox has not been tested against deliberate breakout attempts.

For Python and TypeScript run `python python/12_sessions.py` or
`node typescript/12_sessions.mjs`, and use 13 in place of 12 for the container example.
The Go, C#, Java and Rust runners accept `12` and `13` as topic names.

## Session messages in PostgreSQL

Example 14 gives an `Agent` a `Persistence` whose path is a `postgres://` connection string, and a session id. The agent
loads the session's messages before a run and saves the new ones after it. The example reads the connection string from
`ISH_POSTGRES_URL` and prints a message and does nothing when it is unset:

```bash
export ISH_POSTGRES_URL='postgres://user:password@host/database'
python python/14_postgres_sessions.py
```

The tables `ish_meta` and `ish_records` are created on first use. Each invocation uses a new session id, so its rows stay
in the database until you delete them. The connection string takes `sslmode=disable`, `prefer` or `require`; a TLS
connection verifies the server's certificate. The Go, C#, Java and Rust runners accept `14` as a topic name.

