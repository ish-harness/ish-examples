//! Example 10: Rust guardrails, metrics, and lifecycle callbacks.
//!
//! Guardrail policy and metric aggregation run in Rust. The lifecycle handler is a host
//! callback invoked by the Rust runner for application-specific logging, and
//! lifecycle_observers attaches the Rust-backed MetricsInterceptor so Rust
//! records the metrics itself.
use std::error::Error;
use std::sync::{Arc, Mutex};

use ish_harness::{
    AgentHandlers, AgentRunRequest, AgentRunRequestGuardrails,
    AgentRunRequestGuardrailsToolInputItem, AgentRunRequestGuardrailsToolOutputItem, ClientOptions,
    GuardrailViolationError, HostTool, IshClient, Json, LifecycleHandler, MetricsCreateRequest,
    MetricsInterceptor, MetricsObserverRequest, MetricsSnapshotRequest,
};
use serde_json::json;

use super::helpers::{call, calls, canonical, host_tool, reply, scripted};

fn search_knowledge() -> HostTool {
    host_tool(
        "search_knowledge",
        "Find a short factual answer.",
        json!({"type": "object", "properties": {"topic": {"type": "string"}}, "required": ["topic"]}),
        |arguments| {
            format!(
                "Knowledge on {}: quantum computing uses qubits.",
                arguments["topic"].as_str().unwrap_or("")
            )
        },
    )
}

fn read_vault() -> HostTool {
    host_tool(
        "read_vault",
        "Read an entry from the vault.",
        json!({"type": "object", "properties": {"entry": {"type": "string"}}, "required": ["entry"]}),
        |arguments| {
            format!(
                "Vault entry {}: restricted launch codes.",
                arguments["entry"].as_str().unwrap_or("")
            )
        },
    )
}

fn violation(error: &ish_harness::Error) -> String {
    // Each SDK words the wrapper differently; the Rust policy message is the shared part.
    error
        .message()
        .split_once("Content Policy Violation:")
        .map_or("", |(_, policy)| policy)
        .trim()
        .to_string()
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 10: Guardrails, Metrics & Lifecycle Callbacks ===");
    let client = IshClient::open(ClientOptions::default())?;
    let metrics = MetricsInterceptor::create(&client, MetricsCreateRequest::default())?;
    let events = Arc::new(Mutex::new(Vec::<String>::new()));

    let recorded = events.clone();
    let observe = LifecycleHandler::blocking(move |request, _cancel| {
        if let Some(event) = request.event {
            recorded.lock().unwrap().push(event.as_str().to_string());
        }
        Ok(Json::Null)
    });
    let observer = metrics
        .observer(MetricsObserverRequest::default())?
        .observer;
    let request = AgentRunRequest {
        agent_name: Some("secure_assistant".into()),
        system_prompt: Some("Answer briefly using the supplied knowledge tool.".into()),
        user_prompt: Some("Explain quantum computing.".into()),
        lifecycle_observers: Some(vec![observer]),
        guardrails: Some(AgentRunRequestGuardrails {
            tool_input: Some(vec![AgentRunRequestGuardrailsToolInputItem {
                blocked_keywords: Some(vec!["secret_key".into(), "social security".into()]),
                ..Default::default()
            }]),
            tool_output: Some(vec![AgentRunRequestGuardrailsToolOutputItem {
                blocked_keywords: Some(vec!["restricted".into()]),
                ..Default::default()
            }]),
            ..Default::default()
        }),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        tools: vec![search_knowledge()],
        lifecycle: Some(observe),
        model: Some(scripted(vec![
            calls(vec![call(
                "search_knowledge",
                json!({"topic": "quantum computing"}),
            )]),
            reply("Quantum computing uses qubits."),
        ])),
        ..Default::default()
    };
    let result = client.agent_run(request, handlers, None)?;
    println!("1. Run with guardrails, a lifecycle callback and the Rust metrics observer");
    println!("   Assistant: {}", result.content);
    println!("   Lifecycle events: {}", events.lock().unwrap().join(", "));
    let snapshot = metrics.snapshot(MetricsSnapshotRequest::default())?;
    println!(
        "   Rust metrics: {}",
        canonical(&json!({"calls": snapshot.calls, "errors": snapshot.errors}))
    );

    let blocked_input = AgentRunRequest {
        agent_name: Some("guardrail_input_check".into()),
        user_prompt: Some("Search for the supplied topic.".into()),
        guardrails: Some(AgentRunRequestGuardrails {
            tool_input: Some(vec![AgentRunRequestGuardrailsToolInputItem {
                blocked_keywords: Some(vec!["secret_key".into()]),
                ..Default::default()
            }]),
            ..Default::default()
        }),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        tools: vec![search_knowledge()],
        model: Some(scripted(vec![calls(vec![call(
            "search_knowledge",
            json!({"topic": "secret_key"}),
        )])])),
        ..Default::default()
    };
    match client.agent_run(blocked_input, handlers, None) {
        Ok(_) => println!("2. NOT BLOCKED"),
        Err(error) => {
            let error = GuardrailViolationError::try_from(error)?;
            println!(
                "2. Rust guardrail rejected the tool input: {}",
                violation(&error)
            );
        }
    }

    let blocked_output = AgentRunRequest {
        agent_name: Some("guardrail_output_check".into()),
        user_prompt: Some("Read the vault entry.".into()),
        guardrails: Some(AgentRunRequestGuardrails {
            tool_output: Some(vec![AgentRunRequestGuardrailsToolOutputItem {
                blocked_keywords: Some(vec!["restricted".into()]),
                ..Default::default()
            }]),
            ..Default::default()
        }),
        ..Default::default()
    };
    let handlers = AgentHandlers {
        tools: vec![read_vault()],
        model: Some(scripted(vec![calls(vec![call(
            "read_vault",
            json!({"entry": "alpha"}),
        )])])),
        ..Default::default()
    };
    match client.agent_run(blocked_output, handlers, None) {
        Ok(_) => println!("3. NOT BLOCKED"),
        Err(error) => {
            let error = GuardrailViolationError::try_from(error)?;
            println!(
                "3. Rust guardrail rejected the tool output: {}",
                violation(&error)
            );
        }
    }

    metrics.close()?;
    client.close()?;
    Ok(())
}
