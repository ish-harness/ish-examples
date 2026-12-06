# ISH Examples — Isolated State Harness SDK Examples

This repository contains standalone, runnable examples for **ISH (Isolated State Harness)** across all six supported languages: **Rust**, **Python**, **TypeScript**, **Go**, **C#**, and **Java**. ISH is a Rust-powered runtime for tool-using AI agents and durable workflows.

Start with the [official ISH documentation](https://ish-harness.github.io/), install the shared runtime from the [ish-harness repository](https://github.com/ish-harness/ish-harness), or explore the [ish-code CLI](https://github.com/ish-harness/ish-code). Benchmark methodology and saved measurements are in [ish-benchmarks](https://github.com/ish-harness/ish-benchmarks).

The SDKs use the shared **Rust workspace runtime** through Rust APIs and the versioned C ABI. These examples use each SDK's public APIs and host-language adapters.

---

## Example Coverage Matrix

Each language has a standalone example for each listed topic. The examples use
idiomatic SDK APIs, so their surrounding code and optional details can differ.

| Example Pattern | Rust (`rust/src/examples/`) | Python (`python/`) | TypeScript (`typescript/`) | C# (`csharp/`) | Java (package path) | Go (`go/`) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **01. Quickstart & Context** | `example01_quickstart.rs` | `01_quickstart.py` | `01_quickstart.mjs` | `Example01_Quickstart.cs` | `Example01_Quickstart.java` | `example01_quickstart.go` |
| **02. Durable Workflows** | `example02_workflows.rs` | `02_workflows.py` | `02_workflows.mjs` | `Example02_Workflows.cs` | `Example02_Workflows.java` | `example02_workflows.go` |
| **03. Progressive Skills** | `example03_skills.rs` | `03_skills.py` | `03_skills.mjs` | `Example03_Skills.cs` | `Example03_Skills.java` | `example03_skills.go` |
| **04. Model Context Protocol (MCP)** | `example04_mcp_tools.rs` | `04_mcp_tools.py` | `04_mcp_tools.mjs` | `Example04_McpTools.cs` | `Example04_McpTools.java` | `example04_mcp_tools.go` |
| **05. Subagent Task Preparation** | `example05_subagents.rs` | `05_subagents.py` | `05_subagents.mjs` | `Example05_Subagents.cs` | `Example05_Subagents.java` | `example05_subagents.go` |
| **06. Scoped Memory & AGENTS.md** | `example06_memory.rs` | `06_memory.py` | `06_memory.mjs` | `Example06_Memory.cs` | `Example06_Memory.java` | `example06_memory.go` |
| **07. Sandboxed Virtual Filesystem** | `example07_sandboxed_filesystem.rs` | `07_sandboxed_filesystem.py` | `07_sandboxed_filesystem.mjs` | `Example07_SandboxedFilesystem.cs` | `Example07_SandboxedFilesystem.java` | `example07_sandboxed_filesystem.go` |
| **08. Interactive Approval Gates** | `example08_approval_gates.rs` | `08_approval_gates.py` | `08_approval_gates.mjs` | `Example08_ApprovalGates.cs` | `Example08_ApprovalGates.java` | `example08_approval_gates.go` |
| **09. Streaming & Server Policy** | `example09_streaming_and_server.rs` | `09_streaming_and_server.py` | `09_streaming_and_server.mjs` | `Example09_StreamingAndServer.cs` | `Example09_StreamingAndServer.java` | `example09_streaming_and_server.go` |
| **10. Lifecycle Callbacks, Guardrails & Metrics** | `example10_interceptors_and_guardrails.rs` | `10_interceptors_and_guardrails.py` | `10_interceptors_and_guardrails.mjs` | `Example10_InterceptorsAndGuardrails.cs` | `Example10_InterceptorsAndGuardrails.java` | `example10_interceptors_and_guardrails.go` |
| **11. Sandboxed Workspace Editing** | `example11_cli_coding_agent.rs` | `11_cli_coding_agent.py` | `11_cli_coding_agent.mjs` | `Example11_CliCodingAgent.cs` | `Example11_CliCodingAgent.java` | `example11_cli_coding_agent.go` |

Java example files are under `java/src/main/java/io/github/ishharness/examples/`.

Example 02 first demonstrates replayable durable steps, then runs the unified
`DurableWorkflow` control-flow API with an in-memory `StorageConnector`. The
non-Rust examples define the connector in the host language; Rust uses the
shared `InMemoryStorageConnector`. The second run reuses the same workflow ID
and connector to show parallel branches, a bounded map, Rust-evaluated
conditional looping, and replay without re-running completed callbacks. It
runs offline and needs no LLM API key.

Example 11 is a deterministic sandbox API walkthrough: it reads workspace
guidance and applies/verifies a known edit. It does not ask a model to make the
change; the same manual operation is shown in all six languages.

When using sibling SDK source checkouts instead of registry packages, the SDKs
need language-specific setup in addition to the shared Rust runtime. Run these
from the `ish-examples` directory:

```bash
# Build the shared library used directly by Go, C#, and Java.
(cd ../ish-harness && cargo build -p ish-core --release)

# Build/install the sibling Python SDK into its uv environment.
uv sync --locked --directory ../ish-harness/sdks/python --extra dev

# Install the sibling Java SDK into the local Maven repository.
mvn -f ../ish-harness/sdks/java/pom.xml install -DskipTests

# Build the sibling TypeScript SDK, then link the examples to it.
(cd ../ish-harness/sdks/typescript && npm ci && npm run build:native && npm run build)
(cd typescript && npm install)
```

For Go, C#, and Java, set `ISH_NATIVE_LIBRARY` to the absolute path of the library built above. Rust uses
the sibling crate through a Cargo path dependency. Python uses the uv
environment at `ish-harness/sdks/python`; run an example with
`uv run --locked --project ../ish-harness/sdks/python --extra dev python python/02_workflows.py`.

---

## 1. Python 3.11+ (`python/`)

Install the published Python package from PyPI with:
```bash
pip install ish-harness
```

To use the sibling source checkout instead, follow the setup above; it installs
the local Python SDK and builds its Rust extension.

Set `OPENAI_API_KEY` for examples that use the OpenAI provider. Examples 03,
04, 06, and 10 do not make model API calls and run without an API key. Run an
example directly:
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

## 2. TypeScript / Node.js (`typescript/`)

Install dependencies in `typescript/` first, then run with Node.js 22+:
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

## 3. C# / .NET 10+ (`csharp/`)

Run individual examples directly or run all (substitute `libish_core.so` on Linux or `ish_core.dll` on Windows if setting `ISH_NATIVE_LIBRARY` explicitly):
```bash
# Run specific example (e.g. 01_quickstart, 02_workflows, 07_sandbox, 08_approval, 11_coding)
ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib" dotnet run --project csharp/IshExamples.csproj -- 02_workflows

# Run all examples sequentially
ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib" dotnet run --project csharp/IshExamples.csproj -- all
```

---

## 4. Java JDK 25+ (`java/`)

Uses the finalized Foreign Function & Memory (FFM / Panama) API with zero JNI overhead.

In a source checkout, install the sibling SDK using the setup command above.
Then run one example or the whole suite:
```bash
# Run specific example (e.g. 01_quickstart, 02_workflows, 08_approval_gates, 11_cli_coding_agent)
MAVEN_OPTS="--enable-native-access=ALL-UNNAMED" mvn -f java/pom.xml compile exec:java@02_workflows

# Run all examples sequentially
MAVEN_OPTS="--enable-native-access=ALL-UNNAMED" mvn -f java/pom.xml compile exec:java
```

---

## 5. Rust (`rust/`)

Runs directly against the workspace `ish-core` crate (Rust 1.97+):
```bash
# Run a specific example (e.g. 01_quickstart, 02_workflows, 08_approval_gates, 11_cli_coding_agent)
cargo run --manifest-path rust/Cargo.toml -- 02_workflows

# Run all examples sequentially
cargo run --manifest-path rust/Cargo.toml -- all
```

---

## 6. Go 1.26+ (`go/`)

Uses `cgo` dynamic loading of the `ish_core` shared library (`libish_core.dylib`, `libish_core.so`, or `ish_core.dll`). Build `ish-core` in a local `ish-harness` checkout first, then point `ISH_NATIVE_LIBRARY` at the resulting library. See the [runtime repository build instructions](https://github.com/ish-harness/ish-harness#building-from-source).
```bash
# Run from the ish-harness repository:
cargo build -p ish-core --release

# Run a specific example (substitute libish_core.so on Linux or ish_core.dll on Windows)
(cd go && ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib" go run . 02_workflows)

# Run all examples sequentially
(cd go && ISH_NATIVE_LIBRARY="/absolute/path/to/libish_core.dylib" go run . all)
```
