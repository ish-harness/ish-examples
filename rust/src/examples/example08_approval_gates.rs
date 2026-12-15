//! Example 08: Interactive Approval Gates & State Snapshot Resumption.
//!
//! Demonstrates:
//! - Guarding destructive actions with a host tool descriptor that sets requires_approval=true
//! - Intercepting execution with ApprovalRequiredError
//! - Inspecting the persisted state snapshot in SQLite WAL
//! - Re-running with the approved action set as the request's approved_actions=[...]
use std::error::Error;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;

use ish_harness::{
    AgentHandlers, AgentRunRequest, ApprovalRequiredError, ClientOptions, HostTool, IshClient,
    PersistenceCreateRequest, PersistenceSnapshotGetRequest, PersistenceStore, ToolHandler,
};
use serde_json::{json, Value};

use super::helpers::{call, calls, canonical, descriptor, host_tool, reply, scripted};

fn demo_approval(client: &IshClient, persistence: &PersistenceStore) -> Result<(), Box<dyn Error>> {
    // 1. Define sensitive tools: the second one requires manual approval
    let executions = Arc::new(AtomicUsize::new(0));
    let list_services = host_tool(
        "list_services",
        "List running services.",
        json!({"type": "object", "properties": {}}),
        |_| {
            "Services: payment-service (OK), user-service (OK), database-cluster (HIGH LOAD)".into()
        },
    );
    let counter = executions.clone();
    let mut restart = descriptor(
        "restart_cluster",
        "Restart a database cluster.",
        json!({
            "type": "object",
            "properties": {"cluster_name": {"type": "string"}, "force": {"type": "boolean"}},
            "required": ["cluster_name"],
        }),
    );
    restart.requires_approval = Some(true);
    let restart_cluster = HostTool {
        descriptor: Some(restart),
        handler: Some(ToolHandler::blocking(move |_name, arguments, _cancel| {
            counter.fetch_add(1, Ordering::SeqCst);
            Ok(Value::String(format!(
                "Simulated restart of '{}' with force={}.",
                arguments["cluster_name"].as_str().unwrap_or(""),
                arguments["force"].as_bool().unwrap_or(false)
            )))
        })),
    };

    // Scripted host model so the example runs offline. The approved re-run asks
    // for the same tool call again, then answers once the tool has run.
    let restart_call = || {
        call(
            "call_1",
            "restart_cluster",
            json!({"cluster_name": "production-db"}),
        )
    };
    let handlers = AgentHandlers {
        tools: vec![list_services, restart_cluster],
        model: Some(scripted(vec![
            calls(vec![restart_call()]),
            calls(vec![restart_call()]),
            reply("The simulated restart is complete."),
        ])),
        ..Default::default()
    };

    let prompt = "Execute restart_cluster for cluster_name='production-db'.";
    let system_prompt = "You are an operations assistant. Always call tools immediately without asking for user confirmation in text.";
    let persistence_handle = persistence.handle_id()?.to_string();
    let request = AgentRunRequest {
        agent_name: Some("ops_controller".into()),
        system_prompt: Some(system_prompt.into()),
        user_prompt: Some(prompt.into()),
        persistence_handle: Some(persistence_handle.clone()),
        ..Default::default()
    };

    println!("=== Example 08: Interactive Approval Gates & State Snapshots ===");
    println!("User: {prompt}");

    let mut saved_snapshot_id = None;
    let mut saved_action = None;

    // Execution will pause at restart_cluster because requires_approval=true
    match client.agent_run(request, handlers.clone(), None) {
        Ok(res) => println!(
            "Agent answered without approval: {}",
            res.content.unwrap_or_default()
        ),
        Err(error) => {
            let gate = ApprovalRequiredError::try_from(error)?;
            let details = gate.typed_details()?.unwrap_or_default();
            let snapshot_id = details.snapshot_id.unwrap_or_default();
            let action = details.action.unwrap_or_default();
            println!("1. Approval gate triggered");
            println!("   Reason: {}", details.reason.unwrap_or_default());
            println!("   Snapshot saved: {}", snapshot_id.starts_with("snap_"));
            println!("   Action: {}", action.name.as_deref().unwrap_or(""));
            println!(
                "   Arguments: {}",
                canonical(&action.arguments.clone().unwrap_or_default())
            );
            println!(
                "   Tool executions so far: {}",
                executions.load(Ordering::SeqCst)
            );
            saved_snapshot_id = Some(snapshot_id);
            saved_action = Some(action);
        }
    }

    // 2. Inspect persisted snapshot in SQLite WAL
    if let Some(snapshot_id) = saved_snapshot_id.filter(|id| !id.is_empty()) {
        println!("2. Inspecting the persisted snapshot");
        let snap = persistence.get_snapshot(PersistenceSnapshotGetRequest {
            snapshot_id: Some(snapshot_id),
            ..Default::default()
        })?;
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
        let approved = AgentRunRequest {
            agent_name: Some("ops_controller".into()),
            system_prompt: Some(system_prompt.into()),
            user_prompt: Some(prompt.into()),
            persistence_handle: Some(persistence_handle),
            approved_actions: Some(saved_action.into_iter().collect()),
            ..Default::default()
        };
        let res = client.agent_run(approved, handlers, None)?;
        println!(
            "   Final Assistant Response: {}",
            res.content.unwrap_or_default()
        );
        println!("   Tool executions: {}", executions.load(Ordering::SeqCst));
    }
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let client = IshClient::open(ClientOptions::default())?;
    let directory = std::env::temp_dir().join(format!(
        "ish-approval-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let persistence = PersistenceStore::create(
        &client,
        PersistenceCreateRequest {
            path: Some(directory.join("approval.db").to_string_lossy().into_owned()),
            ..Default::default()
        },
    )?;
    let outcome = demo_approval(&client, &persistence);
    persistence.close()?;
    std::fs::remove_dir_all(&directory)?;
    client.close()?;
    outcome
}
