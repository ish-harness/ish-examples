//! Example 02: Durable Workflows with Step Memoization and Retries.
//!
//! Demonstrates:
//! - Multi-step durable workflows built as a Graph of plain functions and run by Workflow.run_graph
//! - Automatic step memoization (completed steps are replayed from persistence)
//! - Replay execution without re-running completed steps
//! - Parallel branches, a bounded map step and a condition loop evaluated in Rust
//! - A second workflow that keeps its records in memory (no path)
use std::error::Error;
use std::sync::atomic::{AtomicUsize, Ordering as AtomicOrdering};
use std::sync::Arc;

use ish_harness::errors;
use ish_harness::types::{
    CompareOperator, Condition, ConditionCompare, ConditionalBranch, NodeKind, StateReducer,
    WorkflowGraphAddNodeRequest,
};
use ish_harness::{Cancellation, Graph, GraphOptions, Workflow, WorkflowOptions};
use serde_json::{json, Value};

use super::helpers::{canonical, Args};

static FETCH_USER: AtomicUsize = AtomicUsize::new(0);
static ENRICH_PROFILE: AtomicUsize = AtomicUsize::new(0);
static GENERATE_REPORT: AtomicUsize = AtomicUsize::new(0);

/// The workflow state merged with the members a step adds.
fn merged(mut state: Args, additions: Value) -> Value {
    if let Value::Object(extra) = additions {
        state.extend(extra);
    }
    Value::Object(state)
}

// Step functions receive the workflow state and return the next state.
fn fetch_user(state: Args, _: Cancellation) -> Result<Value, errors::Error> {
    FETCH_USER.fetch_add(1, AtomicOrdering::SeqCst);
    Ok(merged(
        state,
        json!({"name": "Ada Lovelace", "role": "Mathematician"}),
    ))
}

fn enrich_profile(state: Args, _: Cancellation) -> Result<Value, errors::Error> {
    ENRICH_PROFILE.fetch_add(1, AtomicOrdering::SeqCst);
    Ok(merged(
        state,
        json!({"projects": ["Analytical Engine", "First Algorithm"], "verified": true}),
    ))
}

fn generate_report(state: Args, _: Cancellation) -> Result<Value, errors::Error> {
    GENERATE_REPORT.fetch_add(1, AtomicOrdering::SeqCst);
    let text = |key: &str| state.get(key).and_then(Value::as_str).unwrap_or("");
    let projects: Vec<&str> = state
        .get("projects")
        .and_then(Value::as_array)
        .map(|items| items.iter().filter_map(Value::as_str).collect())
        .unwrap_or_default();
    let report = format!(
        "Report for {} ({}): verified={}, projects={}",
        text("name"),
        text("role"),
        state
            .get("verified")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        projects.join(", ")
    );
    Ok(merged(state, json!({ "report": report })))
}

fn counts() -> String {
    format!(
        "fetch_user={} enrich_profile={} generate_report={}",
        FETCH_USER.load(AtomicOrdering::SeqCst),
        ENRICH_PROFILE.load(AtomicOrdering::SeqCst),
        GENERATE_REPORT.load(AtomicOrdering::SeqCst)
    )
}

fn run_onboarding(directory: &std::path::Path) -> Result<(), Box<dyn Error>> {
    // Rust runs the steps in order, feeding each output into the next step.
    let graph = Graph::new(GraphOptions::new().entry("fetch_user"))?;
    graph.add_node("fetch_user", fetch_user)?;
    graph.add_node("enrich_profile", enrich_profile)?;
    graph.add_node("generate_report", generate_report)?;
    graph.add_edge("fetch_user", "enrich_profile")?;
    graph.add_edge("enrich_profile", "generate_report")?;
    graph.add_edge("generate_report", "END")?;

    let workflow = Workflow::new(
        "wf_onboarding_ada_001",
        WorkflowOptions::new().path(directory.join("workflow.db").to_string_lossy().into_owned()),
    )?;
    let outcome = (|| -> Result<(), Box<dyn Error>> {
        println!("PART 1: Durable onboarding pipeline with step memoization");
        let run1 = workflow.run_graph(&graph, json!({"user_id": "usr_ada"}))?;
        println!(
            "Run 1 report: {}",
            run1.state["report"].as_str().unwrap_or("")
        );
        println!("Step invocations after run 1: {}", counts());
        let run2 = workflow.run_graph(&graph, json!({"user_id": "usr_ada"}))?;
        println!(
            "Run 2 report: {}",
            run2.state["report"].as_str().unwrap_or("")
        );
        println!("Step invocations after replay: {}", counts());
        Ok(())
    })();
    workflow.close()?;
    graph.close()?;
    outcome
}

fn run_control_flow_example() -> Result<(), Box<dyn Error>> {
    println!("PART 2: Rust-routed fan-out, map, condition loop and replay");
    let calls = Arc::new(AtomicUsize::new(0));

    let step = |compute: fn(&Args) -> Value| {
        let calls = Arc::clone(&calls);
        move |state: Args, _: Cancellation| -> Result<Value, errors::Error> {
            calls.fetch_add(1, AtomicOrdering::SeqCst);
            Ok(compute(&state))
        }
    };

    let graph = Graph::new(GraphOptions::new().entry("start").max_steps(24))?;
    graph.add_node("start", step(|_| json!({})))?;
    graph.add_node("left", step(|_| json!({"ordered": ["left"], "sum": 1})))?;
    graph.add_node("right", step(|_| json!({"ordered": ["right"], "sum": 2})))?;
    graph.add_node_with(
        "join",
        step(|_| json!({})),
        WorkflowGraphAddNodeRequest::new().join(true),
    )?;
    graph.add_node_with(
        "map",
        step(|state| state.get("item").cloned().unwrap_or_default()),
        WorkflowGraphAddNodeRequest::new()
            .kind(NodeKind::MAP_FAN_OUT)
            .items_path("items")
            .output_key("mapped")
            .max_concurrency(2),
    )?;
    graph.add_node_with(
        "draft",
        step(|state| {
            json!({"score": state.get("score").and_then(Value::as_f64).unwrap_or(0.0) + 0.5})
        }),
        WorkflowGraphAddNodeRequest::new().max_visits(4),
    )?;
    graph.add_node("verify", step(|_| json!({})))?;
    graph.add_parallel("start", ["left", "right"])?;
    graph.add_edge("left", "join")?;
    graph.add_edge("right", "join")?;
    graph.add_edge("join", "map")?;
    graph.add_edge("map", "draft")?;
    graph.add_edge("draft", "verify")?;
    graph.add_branch(
        "verify",
        [ConditionalBranch::new(
            Condition::ConditionCompare(
                ConditionCompare::new()
                    .op(CompareOperator::LT)
                    .path("score")
                    .value(json!(1.0)),
            ),
            "draft",
        )],
        "END",
    )?;
    graph.set_reducer("ordered", StateReducer::APPEND)?;
    graph.set_reducer("sum", StateReducer::SUM)?;

    let workflow = Workflow::new("wf-control-flow-example", WorkflowOptions::new())?;
    let initial_state = || json!({"items": ["a", "b", "c"], "score": 0});
    let first = workflow.run_graph(&graph, initial_state())?;
    let calls_after_first = calls.load(AtomicOrdering::SeqCst);
    let replay = workflow.run_graph(&graph, initial_state())?;
    let (first_state, replay_state) = (first.state, replay.state);
    assert_eq!(first_state["mapped"], json!(["a", "b", "c"]));
    assert_eq!(first_state["ordered"], json!(["left", "right"]));
    assert_eq!(first_state["score"].as_f64(), Some(1.0));
    assert!(replay_state == first_state && calls.load(AtomicOrdering::SeqCst) == calls_after_first);
    println!("Graph run: {}", canonical(&first_state));
    println!(
        "Replay callback additions: {}",
        calls.load(AtomicOrdering::SeqCst) - calls_after_first
    );
    graph.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 02: Durable Workflows ===");
    let directory = std::env::temp_dir().join(format!(
        "ish-workflow-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let onboarding = run_onboarding(&directory);
    std::fs::remove_dir_all(&directory)?;
    onboarding.and_then(|_| run_control_flow_example())
}
