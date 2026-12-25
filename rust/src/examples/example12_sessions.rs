use ish_harness::types::{AgentSessionOptions, SessionStartRequest};
use ish_harness::Agent;
use std::error::Error;

pub fn run() -> Result<(), Box<dyn Error>> {
    let options = AgentSessionOptions::new().mode("readonly");
    let session = Agent::new().start_session_with(SessionStartRequest::new().options(options))?;
    println!("Session: {}", session.id()?);
    session.close()?;
    Ok(())
}
