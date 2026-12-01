use std::error::Error;
use std::io;

use ish_harness::persistence::SqliteWalLogger;
use ish_workflows::{
    approve_durable_step, finish_durable_step, prepare_durable_step, DurableStepPreparation,
};
use serde_json::json;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 08: Interactive Approval Gates ===");

    let logger = SqliteWalLogger::in_memory().map_err(io::Error::other)?;
    let wf_id = "wf-deploy-rust";
    let step_name = "deploy";
    let step_key = "deploy-prod-1";
    let input = json!({"service": "billing", "version": "1.2.3"});

    let prep = prepare_durable_step(&logger, wf_id, step_name, step_key, input.clone(), true)
        .map_err(io::Error::other)?;
    let snapshot_id = match prep {
        DurableStepPreparation::PendingApproval { snapshot_id } => snapshot_id,
        other => {
            return Err(
                io::Error::other(format!("expected PendingApproval, got {other:?}")).into(),
            );
        }
    };
    println!("Paused at step '{step_name}' awaiting approval (snapshot: {snapshot_id})");

    approve_durable_step(&logger, &snapshot_id).map_err(io::Error::other)?;
    println!("Approved snapshot {snapshot_id}. Resuming workflow...");

    match prepare_durable_step(&logger, wf_id, step_name, step_key, input.clone(), true)
        .map_err(io::Error::other)?
    {
        DurableStepPreparation::Execute { .. } => {
            let outcome = finish_durable_step(
                &logger,
                wf_id,
                step_name,
                step_key,
                &input,
                Ok(json!({"deployed": true, "version": "1.2.3"})),
                1.0,
            )
            .map_err(io::Error::other)?;
            println!("Resumed output: {:?}", outcome.output);
        }
        other => {
            return Err(io::Error::other(format!("expected Execute after approval, got {other:?}")).into());
        }
    }
    Ok(())
}
