use std::collections::BTreeMap;
use std::error::Error;
use std::io;
use std::sync::{
    atomic::{AtomicUsize, Ordering},
    Arc, Mutex,
};

use async_trait::async_trait;
use ish_harness::persistence::{InMemoryStorageConnector, OverflowPolicy, SqliteWalLogger, WalMode};
use ish_harness::{Condition, ConditionOp, ConditionalBranch, StateReducer, StepHandler, Workflow, WorkflowRunOutcome};
use serde_json::{json, Value};

use super::helpers::canonical;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 02: Durable Workflows ===");
    let directory = std::env::temp_dir().join(format!("ish-workflow-demo-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&directory)?;
    let outcome = run_onboarding(&directory).and_then(|()| run_control_flow());
    let _ = std::fs::remove_dir_all(&directory);
    outcome
}

/// Counts every step invocation and applies the onboarding steps to the workflow state.
#[derive(Default)]
struct OnboardingHandler {
    counts: Mutex<BTreeMap<String, usize>>,
}

impl OnboardingHandler {
    fn summary(&self) -> String {
        let counts = self.counts.lock().unwrap();
        ["fetch_user", "enrich_profile", "generate_report"]
            .iter()
            .map(|name| format!("{name}={}", counts.get(*name).copied().unwrap_or(0)))
            .collect::<Vec<_>>()
            .join(" ")
    }
}

#[async_trait]
impl StepHandler for OnboardingHandler {
    async fn execute(&self, name: &str, state: Value) -> Result<Value, String> {
        *self.counts.lock().unwrap().entry(name.to_string()).or_default() += 1;
        let mut next = state.as_object().cloned().unwrap_or_default();
        match name {
            "fetch_user" => {
                next.insert("name".into(), json!("Ada Lovelace"));
                next.insert("role".into(), json!("Mathematician"));
            }
            "enrich_profile" => {
                next.insert("projects".into(), json!(["Analytical Engine", "First Algorithm"]));
                next.insert("verified".into(), json!(true));
            }
            "generate_report" => {
                let projects: Vec<&str> = next["projects"].as_array().unwrap().iter().filter_map(Value::as_str).collect();
                let report = format!(
                    "Report for {} ({}): verified={}, projects={}",
                    next["name"].as_str().unwrap_or(""),
                    next["role"].as_str().unwrap_or(""),
                    next["verified"].as_bool().unwrap_or(false),
                    projects.join(", ")
                );
                next.insert("report".into(), json!(report));
            }
            other => return Err(format!("unknown step {other}")),
        }
        Ok(Value::Object(next))
    }
}

fn run_onboarding(directory: &std::path::Path) -> Result<(), Box<dyn Error>> {
    let logger = SqliteWalLogger::new(directory.join("workflow.db")).map_err(io::Error::other)?;
    // Rust runs the steps in order, feeding each output into the next step.
    let mut pipeline = Workflow::declarative("fetch_user");
    pipeline
        .add_step("fetch_user", "fetch_user")
        .add_step("enrich_profile", "enrich_profile")
        .add_step("generate_report", "generate_report")
        .add_edge("fetch_user", "enrich_profile")
        .add_edge("enrich_profile", "generate_report")
        .add_edge("generate_report", "END");
    let handler = OnboardingHandler::default();
    let runtime = tokio::runtime::Runtime::new()?;
    let report_of = |outcome: WorkflowRunOutcome| -> Result<String, Box<dyn Error>> {
        match outcome {
            WorkflowRunOutcome::Completed { state, .. } => Ok(state["report"].as_str().unwrap_or("").to_string()),
            other => Err(io::Error::other(format!("unexpected workflow outcome: {other:?}")).into()),
        }
    };

    println!("PART 1: Durable onboarding pipeline with step memoization");
    let run1 = runtime
        .block_on(pipeline.run_declarative(&logger, "wf_onboarding_ada_001", json!({"user_id": "usr_ada"}), &handler))
        .map_err(io::Error::other)?;
    println!("Run 1 report: {}", report_of(run1)?);
    println!("Step invocations after run 1: {}", handler.summary());
    let run2 = runtime
        .block_on(pipeline.run_declarative(&logger, "wf_onboarding_ada_001", json!({"user_id": "usr_ada"}), &handler))
        .map_err(io::Error::other)?;
    println!("Run 2 report: {}", report_of(run2)?);
    println!("Step invocations after replay: {}", handler.summary());
    Ok(())
}

struct ControlFlowHandler(AtomicUsize);

#[async_trait]
impl StepHandler for ControlFlowHandler {
    async fn execute(&self, name: &str, state: serde_json::Value) -> Result<serde_json::Value, String> {
        self.0.fetch_add(1, Ordering::SeqCst);
        match name {
            "left" => Ok(json!({"ordered":["left"],"sum":1})),
            "right" => Ok(json!({"ordered":["right"],"sum":2})),
            "map_item" => {
                tokio::time::sleep(std::time::Duration::from_millis(2)).await;
                Ok(state.get("item").cloned().unwrap_or(serde_json::Value::Null))
            }
            "increment" => Ok(json!({"score":state.get("score").and_then(|v|v.as_f64()).unwrap_or(0.0)+0.5})),
            _ => Ok(json!({})),
        }
    }
}

fn run_control_flow() -> Result<(), Box<dyn Error>> {
    println!("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
    let connector = Arc::new(InMemoryStorageConnector::new());
    let logger = SqliteWalLogger::from_connector(connector, WalMode::Memory, 128, OverflowPolicy::Reject);
    let mut workflow = Workflow::declarative("start");
    workflow.max_steps(24)
        .add_step("start", "noop").add_step("left", "left").add_step("right", "right")
        .add_join_step("join", "noop").add_map_step("map", "map_item", "items", "mapped", 2)
        .add_step("draft", "increment").add_step("verify", "noop")
        .add_parallel("start", vec!["left".into(), "right".into()])
        .add_edge("left", "join").add_edge("right", "join").add_edge("join", "map")
        .add_edge("map", "draft").add_edge("draft", "verify")
        .add_conditional("verify", vec![ConditionalBranch {
            when: Condition::Compare { op: ConditionOp::Lt, path: "score".into(), value: Some(json!(1.0)) },
            to: "draft".into(),
        }], "END")
        .set_reducer("ordered", StateReducer::Append)
        .set_reducer("sum", StateReducer::Sum);
    let handler = ControlFlowHandler(AtomicUsize::new(0));
    let initial = json!({"items":["a","b","c"],"score":0.0});
    let runtime = tokio::runtime::Runtime::new()?;
    let first = runtime.block_on(workflow.run_declarative(&logger, "wf-control-flow-example", initial.clone(), &handler))
        .map_err(io::Error::other)?;
    let after_first = handler.0.load(Ordering::SeqCst);
    let replay = runtime.block_on(workflow.run_declarative(&logger, "wf-control-flow-example", initial, &handler))
        .map_err(io::Error::other)?;
    match (&first, &replay) {
        (WorkflowRunOutcome::Completed { state: a, .. }, WorkflowRunOutcome::Completed { state: b, .. }) if a == b => {
            println!("Connector-backed run: {}", canonical(a));
        }
        _ => return Err(io::Error::other("workflow replay returned an unexpected state").into()),
    }
    let after_replay = handler.0.load(Ordering::SeqCst);
    if after_replay != after_first { return Err(io::Error::other("workflow replay called completed steps again").into()); }
    println!("Replay callback additions: {}", after_replay-after_first);
    Ok(())
}
