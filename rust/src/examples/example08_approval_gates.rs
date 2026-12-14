use std::error::Error;
use std::fs;
use std::io;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;

use ish_harness::engine::{CoreRunnerError, RunnerConfig};
use ish_harness::persistence::SqliteWalLogger;
use ish_harness::Agent;
use serde_json::{json, Value};

use super::helpers::{call, calls, canonical, reply, scripted, FnTool};

pub fn run() -> Result<(), Box<dyn Error>> {
    let directory = std::env::temp_dir().join(format!("ish-approval-demo-{}", std::process::id()));
    fs::create_dir_all(&directory)?;
    let outcome = tokio::runtime::Runtime::new()?.block_on(demo(&directory));
    let _ = fs::remove_dir_all(&directory);
    outcome
}

async fn demo(directory: &std::path::Path) -> Result<(), Box<dyn Error>> {
    let executions = Arc::new(AtomicUsize::new(0));
    let persistence = SqliteWalLogger::new(directory.join("approval.db")).map_err(io::Error::other)?;

    let restart_arguments = json!({"cluster_name": "production-db"});
    let restart_call = call("call_1", "restart_cluster", restart_arguments.clone());

    // Scripted host model so the example runs offline. The approved re-run asks
    // for the same tool call again, then answers once the tool has run.
    let model = scripted(vec![
        calls(vec![restart_call.clone()]),
        calls(vec![restart_call]),
        reply("The simulated restart is complete."),
    ]);
    let build_agent = |approved: Vec<Value>| -> Result<Agent, io::Error> {
        // 1. Define sensitive tools that require manual approval
        let list_services = FnTool::new(
            "list_services",
            "List running services.",
            json!({"type": "object", "properties": {}}),
            |_| Ok("Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)".to_string()),
        );
        let counter = Arc::clone(&executions);
        let restart_cluster = FnTool::with_approval(
            "restart_cluster",
            "Restart a database cluster.",
            json!({
                "type": "object",
                "properties": {"cluster_name": {"type": "string"}, "force": {"type": "boolean"}},
                "required": ["cluster_name"]
            }),
            approved,
            move |args| {
                counter.fetch_add(1, Ordering::SeqCst);
                let force = if args["force"].as_bool().unwrap_or(false) { "True" } else { "False" };
                Ok(format!("Simulated restart of '{}' with force={force}.", args["cluster_name"].as_str().unwrap_or_default()))
            },
        );
        Agent::builder(model.clone())
            .config(RunnerConfig { wal_logger: Some(persistence.clone()), ..RunnerConfig::default() })
            .name("ops_controller")
            .instructions("You are an operations assistant. Always call tools immediately without asking for user confirmation in text.")
            .tools([list_services, restart_cluster])
            .build()
            .map_err(io::Error::other)
    };
    let agent = build_agent(vec![])?;

    println!("=== Example 08: Interactive Approval Gates & State Snapshots ===");
    let prompt = "Execute restart_cluster for cluster_name='production-db'.";
    println!("User: {prompt}");

    // Execution will pause at restart_cluster because requires_approval is set
    let first = agent
        .run_with_history_events_typed(
            "approval-demo".into(),
            Some(agent.system_prompt().to_string()),
            prompt.into(),
            None,
            None,
            None,
            None,
            None,
            None,
        )
        .await;
    let mut saved_snapshot_id = None;
    match first {
        Err(CoreRunnerError::ApprovalRequired(gate)) => {
            saved_snapshot_id = Some(gate.snapshot_id.clone());
            println!("1. Approval gate triggered");
            println!("   Reason: {}", gate.reason);
            println!("   Snapshot saved: {}", gate.snapshot_id.starts_with("snap_"));
            println!("   Action: {}", gate.action["name"].as_str().unwrap_or_default());
            println!("   Arguments: {}", canonical(&gate.action["arguments"]));
            println!("   Tool executions so far: {}", executions.load(Ordering::SeqCst));
        }
        Err(other) => return Err(io::Error::other(other.to_string()).into()),
        Ok(result) => println!("Agent answered without approval: {}", result.content),
    }

    // 2. Inspect persisted snapshot in SQLite WAL
    if let Some(snapshot_id) = saved_snapshot_id {
        println!("2. Inspecting the persisted snapshot");
        if let Some((payload_text, revision)) = persistence.get_snapshot_with_revision(&snapshot_id).map_err(io::Error::other)? {
            let payload: Value = serde_json::from_str(&payload_text)?;
            println!("   Trace recorded: {}", payload["trace_id"].as_str().is_some_and(|id| !id.is_empty()));
            println!("   Status: {}", payload["status"].as_str().unwrap_or_default());
            println!("   Revision: {revision}");
        }

        // 3. Re-run with the exact action a human approved
        println!("3. Re-running with the approved action");
        let approved = build_agent(vec![restart_arguments])?;
        let result = approved.run(prompt).await.map_err(io::Error::other)?;
        println!("   Final Assistant Response: {}", result.content);
        println!("   Tool executions: {}", executions.load(Ordering::SeqCst));
    }
    Ok(())
}
