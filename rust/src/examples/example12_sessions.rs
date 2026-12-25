use ish_harness::Agent;
use std::error::Error;

pub fn run() -> Result<(), Box<dyn Error>> {
    let session = Agent::new().start_session()?;
    println!("Session: {}", session.id()?);
    session.close()?;
    Ok(())
}
