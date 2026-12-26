use ish_harness::types::{AgentSessionOptions, SessionStartRequest};
use ish_harness::Agent;
use std::error::Error;

pub fn run() -> Result<(), Box<dyn Error>> {
    let options = AgentSessionOptions::new().mode("readonly");
    let session = Agent::new().start_session_with(SessionStartRequest::new().options(options))?;
    let session_id = session.id()?; // names the stored session; it differs on every run
    println!("Session opened: {}", if session_id.is_empty() { "no" } else { "yes" });
    session.close()?;
    Ok(())
}
