# ISH Examples

Standalone, runnable examples for **ISH (Isolated State Harness)** in all six supported languages: Rust, Python, TypeScript, Go, C#, and Java.

ISH is a Rust-powered runtime for tool-using AI agents and durable workflows. Every SDK calls the same Rust runtime through Rust APIs or the versioned C ABI. These examples use only each SDK's public API.

## Links

- [ISH documentation](https://ish-harness.github.io/)
- [ish-harness](https://github.com/ish-harness/ish-harness): the runtime and SDKs
- [ish-code](https://github.com/ish-harness/ish-code): the CLI coding agent
- [ish-benchmarks](https://github.com/ish-harness/ish-benchmarks): benchmark methods and results

---

## Example coverage

Each language has one standalone example per topic. Every example number does the same thing in all six languages, with the same APIs and the same printed output, so the output of any language can be compared line by line with another. Models are replaced by a scripted host model provider (or a local stub), so every example runs offline and deterministically.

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

The other languages use the same numbering and file name pattern:

| Language | Folder | File name pattern |
| :--- | :--- | :--- |
| Rust | `rust/src/examples/` | `example02_workflows.rs` |
| Go | `go/` | `example02_workflows.go` |
| C# | `csharp/` | `Example02_Workflows.cs` |
| Java | `java/src/main/java/io/github/ishharness/examples/` | `Example02_Workflows.java` |

### Notes on specific examples

- **01, 05, 08, 09, 10, 11** run real agents against a scripted `HostModelProvider`; the scripted replies make the tool calls, so no model or key is needed.
- **02 (workflows)** runs replayable durable steps, then a workflow graph with parallel branches, a bounded map and a condition loop evaluated in Rust, stored through an in-memory storage connector. The second run reuses the workflow ID and completed callbacks do not run again.
- **04 (MCP)** starts a local MCP server over HTTP, lists its tools through an MCP client and lets an agent call one. The TypeScript example runs the server in a worker thread, because the `McpClient` constructor blocks the calling thread.
- **05 (subagents)** gives the subagent an explicit name and description; the TypeScript SDK rejects a host subagent without a name.
- **07 (sandbox)** In Python, `LocalSandbox` methods are coroutines and must be awaited. The other SDKs also offer synchronous forms.
- **09 (streaming & server)** streams events in process, then serves `/health`, `/run` and `/stream` (SSE) over local HTTP. Python, TypeScript, Go, C# and Java use `AgentHttpServer`. The Rust crate exposes no `AgentHttpServer` handle (it lives behind the C ABI), so the Rust example serves the same three endpoints with a small tokio server built on the crate's `http_server` helpers.

---

## Requirements

| Language | Version | Package |
| :--- | :--- | :--- |
| Python | 3.11+ | `ish-harness` 0.1.5 (PyPI) |
| TypeScript | Node.js 22+ | `ish-harness` 0.1.5 (npm) |
| Rust | 1.97+ | `ish-harness` crate |
| Go | 1.26+ | `github.com/ish-harness/ish-harness/sdks/go/ish` |
| C# | .NET 10+ | `Ish.Harness` |
| Java | JDK 25+ | `io.github.ish-harness:ish-harness` 0.1.5 |

### Model provider keys

None are needed. Every example runs offline against a scripted host model or a local stub.

---

## Using a source checkout

The examples expect the runtime checkout next to this repository:

```text
parent/
  ish-harness/
  ish-examples/
```

Run these commands from the `ish-examples` directory.

```bash
# Build the shared native library.
(cd ../ish-harness && cargo build -p ish-core --release)
export ISH_NATIVE_LIBRARY="$(cd ../ish-harness && pwd)/target/release/libish_core.dylib"

# Python: create the SDK's uv environment.
uv sync --locked --directory ../ish-harness/sdks/python --extra dev

# Java: install the SDK into the local Maven repository.
mvn -f ../ish-harness/sdks/java/pom.xml install -DskipTests

# TypeScript: build the SDK, then link the examples to it.
(cd ../ish-harness/sdks/typescript && npm ci && npm run build:native && npm run build)
(cd typescript && npm install)
```

What to know about this setup:

- **Native library:** on Linux use `libish_core.so`; on Windows use `ish_core.dll`.
- **Same revision:** the native library must come from the same ish-harness revision as the SDK sources. The SDKs require C ABI 3.0 (473 operations).
- **`ISH_NATIVE_LIBRARY`:** Python, Go, C#, and Java load the library from this variable in a source checkout. Python uses `ctypes`; Go uses cgo; C# uses P/Invoke; Java uses the FFM API.
- **TypeScript:** `npm run build:native` builds `ish-core` and copies `libish_core` into the SDK's `native/<platform>/` folder, so `ISH_NATIVE_LIBRARY` is optional.
- **Rust:** uses the sibling crates through Cargo path dependencies.
- **Java version:** `java/pom.xml` depends on SDK version 0.1.5, so the sibling checkout's Java SDK must be at 0.1.5.

---

## Python (`python/`)

Install from PyPI. Example 09 also needs `httpx` for its HTTP client calls.

```bash
pip install ish-harness==0.1.5 httpx
python python/02_workflows.py
```

With a source checkout, set `ISH_NATIVE_LIBRARY` as shown above and run through the SDK's uv environment:

```bash
uv run --locked --project ../ish-harness/sdks/python --extra dev \
  python python/02_workflows.py

# Example 09 adds httpx for the run.
uv run --locked --project ../ish-harness/sdks/python --extra dev --with httpx \
  python python/09_streaming_and_server.py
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
```

---

## TypeScript (`typescript/`)

Install dependencies, then run each example with Node.js 22+:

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
```

---

## C# (`csharp/`)

Pass an example name such as `02_workflows`, or `all`:

```bash
export ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib"

dotnet run --project csharp/IshExamples.csproj -- 02_workflows
dotnet run --project csharp/IshExamples.csproj -- all
```

---

## Java (`java/`)

The Java SDK uses the Foreign Function & Memory (FFM) API, so no JNI is involved. Run one example by its execution ID, or all of them:

```bash
export ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib"
export MAVEN_OPTS="--enable-native-access=ALL-UNNAMED"

mvn -f java/pom.xml compile exec:java@02_workflows
mvn -f java/pom.xml compile exec:java
```

---

## Rust (`rust/`)

Runs directly against the workspace crates:

```bash
cargo run --manifest-path rust/Cargo.toml -- 02_workflows
cargo run --manifest-path rust/Cargo.toml -- all
```

---

## Go (`go/`)

The Go SDK loads the shared library through cgo. Build `ish-core` first, as shown in [Using a source checkout](#using-a-source-checkout).

```bash
export ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib"

(cd go && go run . 02_workflows)
(cd go && go run . all)
```

---

## Control plane

Every SDK can start the optional ISH control plane (an HTTP/SSE service) in-process through `ControlPlaneServer`. It uses the admin API key you pass as an option or through `ISH_ADMIN_API_KEY`; with neither set, it generates one and exposes it on the server object (for example `server.admin_api_key` in Python).

See the [ish-harness README](https://github.com/ish-harness/ish-harness#control-plane-ish-server) for a snippet in each language.
