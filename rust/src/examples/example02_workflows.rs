use std::error::Error;
use std::io;

use ish_harness::hash_sha256;
use ish_harness::{Condition, ConditionOp, ConditionalBranch, StateReducer, StepHandler, Workflow, WorkflowRunOutcome};
use ish_harness::persistence::{InMemoryStorageConnector, OverflowPolicy, SqliteWalLogger, WalMode};
use ish_workflows::{
    finish_durable_step, prepare_durable_step, DurableStepPreparation,
};
use async_trait::async_trait;
use serde_json::json;
use std::sync::{Arc, atomic::{AtomicUsize, Ordering}};

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 02: Durable Workflows ===");

    let logger = SqliteWalLogger::in_memory().map_err(io::Error::other)?;
    let wf_id = "wf-data-pipeline-rust";

    let input1 = json!({"text": "raw_records"});
    match prepare_durable_step(&logger, wf_id, "extract_data", "extract-0", input1.clone(), false)
        .map_err(io::Error::other)?
    {
        DurableStepPreparation::Execute { .. } => {
            let digest = hash_sha256(b"raw_records");
            let outcome = finish_durable_step(
                &logger,
                wf_id,
                "extract_data",
                "extract-0",
                &input1,
                Ok(json!({"hash": digest})),
                1.0,
            )
            .map_err(io::Error::other)?;
            println!("Step 1 extract_data result: {:?}", outcome.output);
        }
        other => println!("Step 1 unexpected state: {:?}", other),
    }

    let input2 = json!({"text": "transformed_records"});
    match prepare_durable_step(&logger, wf_id, "transform_data", "transform-0", input2.clone(), false)
        .map_err(io::Error::other)?
    {
        DurableStepPreparation::Execute { .. } => {
            let digest = hash_sha256(b"transformed_records");
            let outcome = finish_durable_step(
                &logger,
                wf_id,
                "transform_data",
                "transform-0",
                &input2,
                Ok(json!({"hash": digest})),
                1.0,
            )
            .map_err(io::Error::other)?;
            println!("Step 2 transform_data result: {:?}", outcome.output);
        }
        other => println!("Step 2 unexpected state: {:?}", other),
    }

    let replay = prepare_durable_step(&logger, wf_id, "extract_data", "extract-0", input1, false)
        .map_err(io::Error::other)?;
    println!("Replaying extract_data yields cached result: {:?}", replay);

    let steps = logger.get_workflow_steps(wf_id).map_err(io::Error::other)?;
    println!("Workflow Steps Recorded: {}", steps.len());

    run_control_flow()?;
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
            "map_item" => Ok(state.get("item").cloned().unwrap_or(serde_json::Value::Null)),
            "increment" => Ok(json!({"score":state.get("score").and_then(|v|v.as_f64()).unwrap_or(0.0)+0.5})),
            _ => Ok(json!({})),
        }
    }
}

fn run_control_flow() -> Result<(), Box<dyn Error>> {
    println!("\n=== Rust-routed fan-out, map, condition loop, and connector replay ===");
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
            println!("Connector-backed run: {a}");
        }
        _ => return Err(io::Error::other("workflow replay returned an unexpected state").into()),
    }
    let after_replay = handler.0.load(Ordering::SeqCst);
    if after_replay != after_first { return Err(io::Error::other("workflow replay called completed steps again").into()); }
    println!("Replay callback additions: {}", after_replay-after_first);
    Ok(())
}
