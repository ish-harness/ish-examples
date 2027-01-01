//! Example 08: Interactive Approval Gates & State Snapshot Resumption.
//!
//! Demonstrates:
//! - Guarding destructive actions with a Tool that sets requires_approval(true)
//! - Intercepting execution with errors::Error::ApprovalRequired
//! - Inspecting the persisted state snapshot in SQLite WAL
//! - Re-running with the approved action set as the run's approved_actions([...])
use std::error::Error;
use std::sync::atomic::{AtomicUsize, Ordering};

use ish_harness::errors;
use ish_harness::types::{AgentRunRequest, ModelResponse};
use ish_harness::{Agent, Cancellation, Persistence, PersistenceOptions, Tool};
use serde_json::{json, Value};

use super::helpers::{canonical, scripted, tool_call, Args};

static EXECUTIONS: AtomicUsize = AtomicUsize::new(0);

// 1. Define sensitive tools: the second one requires manual approval
fn list_services(_: Args, _: Cancellation) -> Result<&'static str, errors::Error> {
    Ok("Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)")
}

fn restart_cluster(arguments: Args, _: Cancellation) -> Result<String, errors::Error> {
    EXECUTIONS.fetch_add(1, Ordering::SeqCst);
    Ok(format!(
        "Simulated restart of '{}' with force={}.",
        arguments["cluster_name"].as_str().unwrap_or(""),
        arguments
            .get("force")
            .and_then(Value::as_bool)
            .unwrap_or(false)
    ))
}

fn demo_approval(persistence: &Persistence) -> Result<(), Box<dyn Error>> {
    let services = Tool::new("list_services", "List running services.", "", list_services);
    let restart = Tool::new(
        "restart_cluster",
        "Restart a database cluster.",
        "cluster_name: string, force: boolean?",
        restart_cluster,
    )
    .requires_approval(true);

    // Scripted host model so the example runs offline. The approved re-run asks
    // for the same tool call again, then answers once the tool has run.
    let restart_call = || {
        tool_call(
            "call_1",
            "restart_cluster",
            json!({"cluster_name": "production-db"}),
        )
    };
    let agent = Agent::new()
        .name("ops_controller")
        .instructions("You are an operations assistant. Always call tools immediately without asking for user confirmation in text.")
        .tools([&services, &restart])
        .persistence(persistence)
        .model_handler(scripted([
            restart_call(),
            restart_call(),
            ModelResponse::new().content("The simulated restart is complete."),
        ]));

    let prompt = "Execute restart_cluster for cluster_name='production-db'.";
    println!("=== Example 08: Interactive Approval Gates & State Snapshots ===");
    println!("User: {prompt}");

    // Execution will pause at restart_cluster because requires_approval is set
    let gate = match agent.run(prompt) {
        Ok(res) => {
            println!("Agent answered without approval: {}", res.content);
            None
        }
        Err(errors::Error::ApprovalRequired(error)) => {
            let Some(details) = error.details.clone() else {
                return Err(errors::Error::ApprovalRequired(error).into());
            };
            let action = details.action.unwrap_or_default();
            println!("1. Approval gate triggered");
            println!("   Reason: {}", details.reason);
            println!(
                "   Snapshot saved: {}",
                details.snapshot_id.starts_with("snap_")
            );
            println!("   Action: {}", action.name);
            println!(
                "   Arguments: {}",
                canonical(&Value::Object(action.arguments.clone()))
            );
            println!(
                "   Tool executions so far: {}",
                EXECUTIONS.load(Ordering::SeqCst)
            );
            Some((details.snapshot_id, action))
        }
        Err(other) => return Err(other.into()),
    };

    // 2. Inspect persisted snapshot in SQLite WAL
    if let Some((snapshot_id, action)) = gate.filter(|(id, _)| !id.is_empty()) {
        println!("2. Inspecting the persisted snapshot");
        let snap = persistence.snapshot(&snapshot_id)?;
        let payload = snap.payload.unwrap_or_default();
        let trace_recorded = payload
            .get("trace_id")
            .and_then(Value::as_str)
            .is_some_and(|id| !id.is_empty());
        println!("   Trace recorded: {trace_recorded}");
        println!("   Status: {}", payload["status"].as_str().unwrap_or(""));
        println!("   Revision: {}", snap.revision.unwrap_or_default());

        // 3. Re-run with the exact action a human approved
        println!("3. Re-running with the approved action");
        let res = agent.run_with(prompt, AgentRunRequest::new().approved_actions([action]))?;
        println!("   Final Assistant Response: {}", res.content);
        println!("   Tool executions: {}", EXECUTIONS.load(Ordering::SeqCst));
    }
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let directory = std::env::temp_dir().join(format!(
        "ish-approval-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let persistence =
        Persistence::new(
        PersistenceOptions::new().path(directory.join("approval.db").to_string_lossy().into_owned()),
    )?;
    let outcome = demo_approval(&persistence);
    persistence.close()?;
    std::fs::remove_dir_all(&directory)?;
    outcome
}
