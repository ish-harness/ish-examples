use std::error::Error;

use ish_harness::{GuardrailChecker, MetricsAccumulator};

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 10: Guardrails & Metrics ===");

    let checker = GuardrailChecker::new(
        vec!["rm -rf".to_string(), "drop database".to_string()],
        vec!["API_SECRET_KEY".to_string()],
    );
    println!("Safe check violation: {:?}", checker.check("SELECT * FROM Orders;"));
    if let Some((kind, msg)) = checker.check("rm -rf /data") {
        println!("Blocked violation [{kind}]: {msg}");
    }

    let metrics = MetricsAccumulator::default();
    metrics.record_call("tool", Some(15.5));
    metrics.record_call("agent", Some(102.3));
    let snapshot = metrics.snapshot();
    println!("Metrics snapshot: {snapshot:?}");
    Ok(())
}
