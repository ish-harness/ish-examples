use std::error::Error;
use std::io;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use ish_harness::engine::{GuardrailStages, RunnerConfig};
use ish_harness::interceptors::{LifecycleContext, LifecycleEvent, LifecycleObserver};
use ish_harness::{Agent, GuardrailChecker, MetricsAccumulator};
use serde_json::json;

use super::helpers::{call, calls, canonical, reply, scripted, FnTool};

/// The Rust-backed metrics observer plus a host callback that records each lifecycle event name.
struct Observer {
    events: Arc<Mutex<Vec<String>>>,
    metrics: MetricsAccumulator,
}

#[async_trait]
impl LifecycleObserver for Observer {
    async fn dispatch(&self, event: LifecycleEvent, context: &mut LifecycleContext, _chunk: Option<&str>) -> Result<(), String> {
        self.events.lock().unwrap().push(event.as_str().to_string());
        self.metrics.on_lifecycle(&json!({
            "event": event.as_str(),
            "context": {"entity_type": context.entity_type, "duration_ms": context.duration_ms},
        }));
        Ok(())
    }
}

fn guardrails(tool_input: &[&str], tool_output: &[&str]) -> GuardrailStages {
    let checker = |keywords: &[&str]| {
        if keywords.is_empty() {
            vec![]
        } else {
            vec![GuardrailChecker::new(vec![], keywords.iter().map(|word| word.to_string()).collect())]
        }
    };
    GuardrailStages { tool_input: checker(tool_input), tool_output: checker(tool_output), ..GuardrailStages::default() }
}

/// Each SDK words the wrapper differently; the Rust policy message is the shared part.
fn violation(error: &str) -> Option<String> {
    error.split_once("Content Policy Violation:").map(|(_, message)| message.trim().to_string())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
    let search_knowledge = FnTool::new(
        "search_knowledge",
        "Find a short factual answer.",
        json!({"type": "object", "properties": {"topic": {"type": "string"}}, "required": ["topic"]}),
        |args| Ok(format!("Knowledge on {}: quantum computing uses qubits.", args["topic"].as_str().unwrap_or_default())),
    );
    let read_vault = FnTool::new(
        "read_vault",
        "Read an entry from the vault.",
        json!({"type": "object", "properties": {"entry": {"type": "string"}}, "required": ["entry"]}),
        |args| Ok(format!("Vault entry {}: restricted launch codes.", args["entry"].as_str().unwrap_or_default())),
    );

    let runtime = tokio::runtime::Runtime::new()?;
    runtime.block_on(async {
        let events = Arc::new(Mutex::new(Vec::new()));
        let metrics = MetricsAccumulator::default();
        let observer = Observer { events: Arc::clone(&events), metrics: metrics.clone() };
        let agent = Agent::builder(scripted(vec![
            calls(vec![call("call_1", "search_knowledge", json!({"topic": "quantum computing"}))]),
            reply("Quantum computing uses qubits."),
        ]))
        .config(RunnerConfig {
            lifecycle_observer: Some(Arc::new(observer)),
            guardrails: guardrails(&["secret_key", "social security"], &["restricted"]),
            ..RunnerConfig::default()
        })
        .name("secure_assistant")
        .instructions("Answer briefly using the supplied knowledge tool.")
        .tool(search_knowledge.clone())
        .build()
        .map_err(io::Error::other)?;
        let result = agent.run("Explain quantum computing.").await.map_err(io::Error::other)?;
        println!("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
        println!("   Assistant: {}", result.content);
        println!("   Lifecycle events: {}", events.lock().unwrap().join(", "));
        let snapshot = metrics.snapshot();
        println!("   Rust metrics: {}", canonical(&json!({"calls": snapshot.calls, "errors": snapshot.errors})));

        let blocked_input = Agent::builder(scripted(vec![calls(vec![call("call_1", "search_knowledge", json!({"topic": "secret_key"}))])]))
            .config(RunnerConfig { guardrails: guardrails(&["secret_key"], &[]), ..RunnerConfig::default() })
            .name("guardrail_input_check")
            .tool(search_knowledge)
            .build()
            .map_err(io::Error::other)?;
        match blocked_input.run("Search for the supplied topic.").await {
            Err(error) if error.contains("GuardrailViolationError") => {
                println!("2. Rust guardrail rejected the tool input: {}", violation(&error).unwrap_or(error))
            }
            _ => println!("2. NOT BLOCKED"),
        }

        let blocked_output = Agent::builder(scripted(vec![calls(vec![call("call_1", "read_vault", json!({"entry": "alpha"}))])]))
            .config(RunnerConfig { guardrails: guardrails(&[], &["restricted"]), ..RunnerConfig::default() })
            .name("guardrail_output_check")
            .tool(read_vault)
            .build()
            .map_err(io::Error::other)?;
        match blocked_output.run("Read the vault entry.").await {
            Err(error) if error.contains("GuardrailViolationError") => {
                println!("3. Rust guardrail rejected the tool output: {}", violation(&error).unwrap_or(error))
            }
            _ => println!("3. NOT BLOCKED"),
        }
        Ok(())
    })
}
