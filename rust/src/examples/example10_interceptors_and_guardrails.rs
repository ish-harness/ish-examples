//! Example 10: Rust guardrails, metrics, and lifecycle callbacks.
//!
//! Guardrail policy and metric aggregation run in Rust. The on_lifecycle member is a host
//! function invoked by the Rust runner for application-specific logging, and the
//! lifecycle_observers member attaches the Rust-backed Metrics observer so Rust
//! records the metrics itself.
use std::error::Error;
use std::sync::{Arc, Mutex};

use ish_harness::errors;
use ish_harness::types::{GuardrailRules, GuardrailSet, LifecycleRequest, ModelResponse};
use ish_harness::{Agent, Cancellation, Metrics, Tool};
use serde_json::{json, Value};

use super::helpers::{canonical, scripted, tool_call, Args};

fn search_knowledge(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    Ok(format!(
        "Knowledge on {}: quantum computing uses qubits.",
        arguments["topic"].as_str().unwrap_or("")
    ))
}

fn read_vault(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    Ok(format!(
        "Vault entry {}: restricted launch codes.",
        arguments["entry"].as_str().unwrap_or("")
    ))
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
    let search = Tool::new(
        "search_knowledge",
        "Find a short factual answer.",
        "topic: string",
        search_knowledge,
    );
    let vault = Tool::new(
        "read_vault",
        "Read an entry from the vault.",
        "entry: string",
        read_vault,
    );
    let metrics = Metrics::new()?;
    let events = Arc::new(Mutex::new(Vec::<String>::new()));

    let recorded = Arc::clone(&events);
    let agent = Agent::new()
        .name("secure_assistant")
        .instructions("Answer briefly using the supplied knowledge tool.")
        .tools([&search])
        .lifecycle_observers([metrics.observer()?])
        .guardrails(
            GuardrailSet::new()
                .tool_input([
                    GuardrailRules::new().blocked_keywords(["secret_key", "social security"])
                ])
                .tool_output([GuardrailRules::new().blocked_keywords(["restricted"])]),
        )
        .on_lifecycle(move |request: LifecycleRequest| {
            recorded
                .lock()
                .unwrap()
                .push(request.event.as_str().to_string());
            Ok(Value::Null)
        })
        .model_handler(scripted([
            tool_call(
                "call_1",
                "search_knowledge",
                json!({"topic": "quantum computing"}),
            ),
            ModelResponse::new().content("Quantum computing uses qubits."),
        ]));
    let result = agent.run("Explain quantum computing.")?;
    println!("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
    println!("   Assistant: {}", result.content);
    println!("   Lifecycle events: {}", events.lock().unwrap().join(", "));
    let snapshot = metrics.snapshot()?;
    println!(
        "   Rust metrics: {}",
        canonical(&json!({"calls": snapshot.calls, "errors": snapshot.errors}))
    );

    let blocked_input = Agent::new()
        .name("guardrail_input_check")
        .tools([&search])
        .guardrails(
            GuardrailSet::new()
                .tool_input([GuardrailRules::new().blocked_keywords(["secret_key"])]),
        )
        .model_handler(scripted([tool_call(
            "call_2",
            "search_knowledge",
            json!({"topic": "secret_key"}),
        )]));
    match blocked_input.run("Search for the supplied topic.") {
        Ok(_) => println!("2. NOT BLOCKED"),
        Err(errors::Error::GuardrailViolation(error)) => {
            println!("2. Rust guardrail rejected the tool input: {error}");
        }
        Err(other) => return Err(other.into()),
    }

    let blocked_output = Agent::new()
        .name("guardrail_output_check")
        .tools([&vault])
        .guardrails(
            GuardrailSet::new()
                .tool_output([GuardrailRules::new().blocked_keywords(["restricted"])]),
        )
        .model_handler(scripted([tool_call(
            "call_3",
            "read_vault",
            json!({"entry": "alpha"}),
        )]));
    match blocked_output.run("Read the vault entry.") {
        Ok(_) => println!("3. NOT BLOCKED"),
        Err(errors::Error::GuardrailViolation(error)) => {
            println!("3. Rust guardrail rejected the tool output: {error}");
        }
        Err(other) => return Err(other.into()),
    }

    metrics.close()?;
    Ok(())
}
