//! Example 02: Durable Workflows with Step Memoization and Retries.
//!
//! Demonstrates:
//! - Multi-step durable workflows built with WorkflowGraphBuilder and run by DurableWorkflow.run_graph
//! - Automatic step memoization (completed steps are replayed from persistence)
//! - Replay execution without re-running completed steps
//! - Parallel branches, a bounded map step and a condition loop evaluated in Rust
//! - A host storage connector that keeps the workflow records in memory
use std::cmp::Ordering;
use std::collections::BTreeMap;
use std::error::Error;
use std::sync::atomic::{AtomicUsize, Ordering as AtomicOrdering};
use std::sync::{Arc, Mutex};

use ish_harness::{
    Cancellation, CompareOperator, Condition, ConditionCompare, ConditionalBranch, DurableWorkflow,
    DurableWorkflowOptions, GraphNode, IshClient, NodeKind, PersistenceCreateRequest,
    PersistenceOpenConnectorRequest, StateReducer, StorageDelete, StorageGet, StorageHandler,
    StoragePut, StoragePutIf, StorageQuery, StorageRecord, StorageRequest, ToolHandler, WalMode,
    WorkflowGraph, WorkflowGraphAddConditionalRequest, WorkflowGraphAddEdgeRequest,
    WorkflowGraphAddNodeRequest, WorkflowGraphAddParallelRequest, WorkflowGraphBuildRequest,
    WorkflowGraphBuilder, WorkflowGraphCreateRequest, WorkflowGraphRunRequest,
    WorkflowGraphSetReducerRequest,
};
use serde_json::{json, Value};

use super::helpers::canonical;

static FETCH_USER: AtomicUsize = AtomicUsize::new(0);
static ENRICH_PROFILE: AtomicUsize = AtomicUsize::new(0);
static GENERATE_REPORT: AtomicUsize = AtomicUsize::new(0);

/// The workflow state merged with the members a step adds.
fn merged(state: Value, additions: Value) -> Value {
    let mut state = state;
    if let (Some(target), Some(extra)) = (state.as_object_mut(), additions.as_object()) {
        for (key, value) in extra {
            target.insert(key.clone(), value.clone());
        }
    }
    state
}

// Step handlers receive the step name and the workflow state and return the next state.
fn fetch_user(
    _name: String,
    state: Value,
    _cancel: Option<&Cancellation>,
) -> Result<Value, ish_harness::Error> {
    FETCH_USER.fetch_add(1, AtomicOrdering::SeqCst);
    Ok(merged(
        state,
        json!({"name": "Ada Lovelace", "role": "Mathematician"}),
    ))
}

fn enrich_profile(
    _name: String,
    state: Value,
    _cancel: Option<&Cancellation>,
) -> Result<Value, ish_harness::Error> {
    ENRICH_PROFILE.fetch_add(1, AtomicOrdering::SeqCst);
    Ok(merged(
        state,
        json!({"projects": ["Analytical Engine", "First Algorithm"], "verified": true}),
    ))
}

fn generate_report(
    _name: String,
    state: Value,
    _cancel: Option<&Cancellation>,
) -> Result<Value, ish_harness::Error> {
    GENERATE_REPORT.fetch_add(1, AtomicOrdering::SeqCst);
    let projects: Vec<&str> = state["projects"]
        .as_array()
        .map(|items| items.iter().filter_map(Value::as_str).collect())
        .unwrap_or_default();
    let report = format!(
        "Report for {} ({}): verified={}, projects={}",
        state["name"].as_str().unwrap_or(""),
        state["role"].as_str().unwrap_or(""),
        state["verified"].as_bool().unwrap_or(false),
        projects.join(", ")
    );
    Ok(merged(state, json!({ "report": report })))
}

/// Example host storage adapter; Rust retains WAL and workflow semantics.
#[derive(Default)]
struct MemoryConnector {
    rows: Mutex<BTreeMap<(String, String), StorageRecord>>,
}

/// The record's members by name: its revision plus the members Rust does not model.
fn fields(record: &StorageRecord) -> BTreeMap<String, Value> {
    let mut fields = record.extra.clone();
    fields.insert("revision".into(), json!(record.revision));
    fields
}

fn order(left: Option<&Value>, right: Option<&Value>) -> Ordering {
    match (left, right) {
        (Some(Value::Number(a)), Some(Value::Number(b))) => a
            .as_f64()
            .partial_cmp(&b.as_f64())
            .unwrap_or(Ordering::Equal),
        (Some(Value::String(a)), Some(Value::String(b))) => a.cmp(b),
        (None, Some(_)) | (Some(Value::Null), Some(_)) => Ordering::Greater,
        (Some(_), None) | (Some(_), Some(Value::Null)) => Ordering::Less,
        _ => Ordering::Equal,
    }
}

impl MemoryConnector {
    fn handle(&self, request: StorageRequest) -> Result<Value, ish_harness::Error> {
        let mut rows = self.rows.lock().unwrap();
        let slot = |collection: &Option<String>, key: &Option<String>| {
            (
                collection.clone().unwrap_or_default(),
                key.clone().unwrap_or_default(),
            )
        };
        match request {
            StorageRequest::StorageGet(StorageGet {
                collection, key, ..
            }) => Ok(rows
                .get(&slot(&collection, &key))
                .map_or(Value::Null, |row| json!(row))),
            StorageRequest::StoragePut(StoragePut {
                collection,
                key,
                record,
                ..
            }) => {
                rows.insert(slot(&collection, &key), record.unwrap_or_default());
                Ok(Value::Null)
            }
            StorageRequest::StoragePutIf(StoragePutIf {
                collection,
                key,
                record,
                expected_revision,
                ..
            }) => {
                let slot = slot(&collection, &key);
                if rows.get(&slot).and_then(|row| row.revision) != expected_revision {
                    return Ok(json!(false));
                }
                rows.insert(slot, record.unwrap_or_default());
                Ok(json!(true))
            }
            StorageRequest::StorageQuery(StorageQuery {
                collection,
                filters,
                order_by,
                descending,
                limit,
                ..
            }) => {
                let collection = collection.unwrap_or_default();
                let filters = filters
                    .as_ref()
                    .and_then(Value::as_object)
                    .cloned()
                    .unwrap_or_default();
                let mut found: Vec<&StorageRecord> = rows
                    .iter()
                    .filter(|((name, _), row)| {
                        *name == collection
                            && filters
                                .iter()
                                .all(|(key, value)| fields(row).get(key) == Some(value))
                    })
                    .map(|(_, row)| row)
                    .collect();
                if let Some(field) = order_by.filter(|field| !field.is_empty()) {
                    found.sort_by(|a, b| order(fields(a).get(&field), fields(b).get(&field)));
                    if descending.unwrap_or(false) {
                        found.reverse();
                    }
                }
                if let Some(limit) = limit {
                    found.truncate(limit.max(0) as usize);
                }
                Ok(json!(found))
            }
            StorageRequest::StorageDelete(StorageDelete {
                collection, key, ..
            }) => Ok(json!(rows.remove(&slot(&collection, &key)).is_some())),
            other => Err(ish_harness::Error::new(
                format!("unsupported storage request: {other:?}"),
                None,
                None,
                None,
            )),
        }
    }
}

fn node(id: &str, kind: NodeKind) -> GraphNode {
    GraphNode {
        id: Some(id.into()),
        kind: Some(kind),
        handler: Some(id.into()),
        ..Default::default()
    }
}

fn add_step(
    builder: &WorkflowGraphBuilder,
    id: &str,
    options: impl FnOnce(&mut GraphNode),
) -> Result<(), ish_harness::Error> {
    let mut step = node(id, NodeKind::STEP);
    options(&mut step);
    builder.add_node(WorkflowGraphAddNodeRequest {
        node: Some(step),
        ..Default::default()
    })?;
    Ok(())
}

fn add_edge(
    builder: &WorkflowGraphBuilder,
    from: &str,
    to: &str,
) -> Result<(), ish_harness::Error> {
    builder.add_edge(WorkflowGraphAddEdgeRequest {
        from: Some(from.into()),
        to: Some(to.into()),
        ..Default::default()
    })?;
    Ok(())
}

fn counts() -> String {
    format!(
        "fetch_user={} enrich_profile={} generate_report={}",
        FETCH_USER.load(AtomicOrdering::SeqCst),
        ENRICH_PROFILE.load(AtomicOrdering::SeqCst),
        GENERATE_REPORT.load(AtomicOrdering::SeqCst)
    )
}

/// The graph the builder produced, as the typed graph a run takes.
fn graph_of(builder: &WorkflowGraphBuilder) -> Result<WorkflowGraph, Box<dyn Error>> {
    let built = builder.build(WorkflowGraphBuildRequest::default())?;
    Ok(built.graph.ok_or("the builder returned no graph")?)
}

fn run_onboarding(client: &IshClient, directory: &std::path::Path) -> Result<(), Box<dyn Error>> {
    // Rust runs the steps in order, feeding each output into the next step.
    let builder = WorkflowGraphBuilder::create(
        client,
        WorkflowGraphCreateRequest {
            entry: Some("fetch_user".into()),
            ..Default::default()
        },
    )?;
    for step in ["fetch_user", "enrich_profile", "generate_report"] {
        add_step(&builder, step, |_| {})?;
    }
    add_edge(&builder, "fetch_user", "enrich_profile")?;
    add_edge(&builder, "enrich_profile", "generate_report")?;
    add_edge(&builder, "generate_report", "END")?;
    let graph = graph_of(&builder)?;
    builder.close()?;

    let workflow = DurableWorkflow::create(
        client,
        PersistenceCreateRequest {
            path: Some(directory.join("workflow.db").to_string_lossy().into_owned()),
            ..Default::default()
        },
        DurableWorkflowOptions {
            workflow_id: Some("wf_onboarding_ada_001".into()),
        },
    )?;
    let handlers = BTreeMap::from([
        ("fetch_user".to_string(), ToolHandler::blocking(fetch_user)),
        (
            "enrich_profile".to_string(),
            ToolHandler::blocking(enrich_profile),
        ),
        (
            "generate_report".to_string(),
            ToolHandler::blocking(generate_report),
        ),
    ]);
    let outcome = (|| -> Result<(), Box<dyn Error>> {
        println!("PART 1: Durable onboarding pipeline with step memoization");
        let request = || WorkflowGraphRunRequest {
            graph: Some(graph.clone()),
            initial_state: Some(json!({"user_id": "usr_ada"})),
            ..Default::default()
        };
        let run1 = workflow.run_graph(request(), handlers.clone(), None, None)?;
        println!(
            "Run 1 report: {}",
            run1.state.unwrap_or_default()["report"]
                .as_str()
                .unwrap_or("")
        );
        println!("Step invocations after run 1: {}", counts());
        let run2 = workflow.run_graph(request(), handlers.clone(), None, None)?;
        println!(
            "Run 2 report: {}",
            run2.state.unwrap_or_default()["report"]
                .as_str()
                .unwrap_or("")
        );
        println!("Step invocations after replay: {}", counts());
        Ok(())
    })();
    workflow.close()?;
    outcome
}

fn run_control_flow_example(client: &IshClient) -> Result<(), Box<dyn Error>> {
    println!("PART 2: Rust-routed fan-out, map, condition loop and connector replay");
    let connector = Arc::new(MemoryConnector::default());
    let store = client.open_persistence_connector(
        PersistenceOpenConnectorRequest {
            mode: Some(WalMode::MEMORY),
            ..Default::default()
        },
        StorageHandler::blocking(move |request, _cancel| connector.handle(request)),
        None,
    )?;
    let calls = Arc::new(AtomicUsize::new(0));

    let step = |compute: fn(&Value) -> Value| {
        let calls = calls.clone();
        ToolHandler::blocking(move |_name, state, _cancel| {
            calls.fetch_add(1, AtomicOrdering::SeqCst);
            Ok(compute(&state))
        })
    };
    let handlers = BTreeMap::from([
        ("start".to_string(), step(|_| json!({}))),
        (
            "left".to_string(),
            step(|_| json!({"ordered": ["left"], "sum": 1})),
        ),
        (
            "right".to_string(),
            step(|_| json!({"ordered": ["right"], "sum": 2})),
        ),
        ("join".to_string(), step(|_| json!({}))),
        ("map".to_string(), step(|state| state["item"].clone())),
        (
            "draft".to_string(),
            step(|state| json!({"score": state["score"].as_f64().unwrap_or(0.0) + 0.5})),
        ),
        ("verify".to_string(), step(|_| json!({}))),
    ]);

    let builder = WorkflowGraphBuilder::create(
        client,
        WorkflowGraphCreateRequest {
            entry: Some("start".into()),
            max_steps: Some(24),
            ..Default::default()
        },
    )?;
    add_step(&builder, "start", |_| {})?;
    add_step(&builder, "left", |_| {})?;
    add_step(&builder, "right", |_| {})?;
    add_step(&builder, "join", |node| node.join = Some(true))?;
    let mut map = node("map", NodeKind::MAP_FAN_OUT);
    map.items_path = Some("items".into());
    map.output_key = Some("mapped".into());
    map.max_concurrency = Some(2);
    builder.add_node(WorkflowGraphAddNodeRequest {
        node: Some(map),
        ..Default::default()
    })?;
    add_step(&builder, "draft", |node| node.max_visits = Some(4))?;
    add_step(&builder, "verify", |_| {})?;
    builder.add_parallel(WorkflowGraphAddParallelRequest {
        from: Some("start".into()),
        targets: Some(vec!["left".into(), "right".into()]),
        ..Default::default()
    })?;
    add_edge(&builder, "left", "join")?;
    add_edge(&builder, "right", "join")?;
    add_edge(&builder, "join", "map")?;
    add_edge(&builder, "map", "draft")?;
    add_edge(&builder, "draft", "verify")?;
    builder.add_conditional(WorkflowGraphAddConditionalRequest {
        from: Some("verify".into()),
        branches: Some(vec![ConditionalBranch {
            when: Some(Condition::ConditionCompare(ConditionCompare {
                op: Some(CompareOperator::LT),
                path: Some("score".into()),
                value: Some(json!(1.0)),
            })),
            to: Some("draft".into()),
        }]),
        default: Some("END".into()),
        ..Default::default()
    })?;
    builder.set_reducer(WorkflowGraphSetReducerRequest {
        field: Some("ordered".into()),
        reducer: Some(StateReducer::APPEND),
        ..Default::default()
    })?;
    builder.set_reducer(WorkflowGraphSetReducerRequest {
        field: Some("sum".into()),
        reducer: Some(StateReducer::SUM),
        ..Default::default()
    })?;
    let graph = graph_of(&builder)?;
    builder.close()?;

    let workflow = DurableWorkflow::borrow(
        client,
        store.handle_id()?,
        DurableWorkflowOptions {
            workflow_id: Some("wf-control-flow-example".into()),
        },
    );
    let request = || WorkflowGraphRunRequest {
        graph: Some(graph.clone()),
        initial_state: Some(json!({"items": ["a", "b", "c"], "score": 0})),
        ..Default::default()
    };
    let first = workflow.run_graph(request(), handlers.clone(), None, None)?;
    let calls_after_first = calls.load(AtomicOrdering::SeqCst);
    let replay = workflow.run_graph(request(), handlers.clone(), None, None)?;
    let (first_state, replay_state) = (
        first.state.unwrap_or_default(),
        replay.state.unwrap_or_default(),
    );
    assert_eq!(first_state["mapped"], json!(["a", "b", "c"]));
    assert_eq!(first_state["ordered"], json!(["left", "right"]));
    assert_eq!(first_state["score"].as_f64(), Some(1.0));
    assert!(replay_state == first_state && calls.load(AtomicOrdering::SeqCst) == calls_after_first);
    println!("Connector-backed run: {}", canonical(&first_state));
    println!(
        "Replay callback additions: {}",
        calls.load(AtomicOrdering::SeqCst) - calls_after_first
    );
    store.close()?;
    Ok(())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 02: Durable Workflows ===");
    let client = IshClient::open(Default::default())?;
    let directory = std::env::temp_dir().join(format!(
        "ish-workflow-demo-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_nanos()
    ));
    std::fs::create_dir_all(&directory)?;
    let onboarding = run_onboarding(&client, &directory);
    std::fs::remove_dir_all(&directory)?;
    let outcome = onboarding.and_then(|_| run_control_flow_example(&client));
    client.close()?;
    outcome
}
