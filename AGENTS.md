# Agent Guidelines & Operational Manual (`AGENTS.md`)

This document is the operational manual and specification for AI coding agents operating within the `ish-examples` repository.

---

## 1. Scope & Repository Context

`ish-examples` showcases verified, production-grade usage patterns of the ISH runtime across all 6 supported language ecosystems:
- Python, TypeScript, Rust, Go, C#, Java.

---

## 2. Invariants & Rules for AI Agents

1. **Working Code Only**:
   - Every example you create or modify must be verified to compile and run against the current release or local build of the respective SDK.
   - Do not invent hypothetical APIs or import paths. Refer strictly to the SDK public API surface.
2. **Context & Handle Conventions**:
   - Use `ContextStore` as the standard context storage class name across all SDK examples (in Python, `ContextStore` is exported from `ish`).
   - Clearly document how bulky data ($DATA handles) and execution-scoped source registers ($SOURCE_DATA) pass between tools.
3. **No Hardcoded Credentials**:
   - Always read credentials and endpoints from standard environment variables with helpful error messages if missing.
4. **Clean Git Hygiene**:
   - Do not commit virtual environments (`.venv/`), build artifacts (`target/`, `bin/`, `obj/`, `dist/`), package managers lockfiles from test runs, or `.DS_Store` files.
