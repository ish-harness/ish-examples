//! Example 14: save session messages to PostgreSQL automatically. Set ISH_POSTGRES_URL to a postgres:// connection
//! string. An Agent with a Persistence and a session_id loads the session's messages before a run and saves the new
//! ones after it; the application writes no save loop.
use std::error::Error;
use std::time::{SystemTime, UNIX_EPOCH};

use ish_harness::types::ModelResponse;
use ish_harness::{Agent, Persistence, PersistenceOptions};

use super::helpers::scripted;

/// One run with its own Persistence and Agent, as after a restart; returns the stored roles.
fn ask(url: &str, session_id: &str, prompt: &str, answer: &str) -> Result<Vec<String>, Box<dyn Error>> {
    let persistence = Persistence::new(PersistenceOptions::new().path(url))?;
    // A scripted host model keeps the example free of model keys.
    Agent::new()
        .persistence(&persistence)
        .session_id(session_id)
        .model_handler(scripted([ModelResponse::new().content(answer)]))
        .run(prompt)?;
    let messages = persistence.session_messages(session_id)?;
    persistence.close()?;
    Ok(messages.into_iter().map(|message| message.role).collect())
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let url = std::env::var("ISH_POSTGRES_URL").unwrap_or_default();
    if url.is_empty() {
        println!("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.");
        return Ok(());
    }
    // a new session for every invocation
    let session_id = format!("example-14-{}", SystemTime::now().duration_since(UNIX_EPOCH)?.as_nanos());
    let first = ask(&url, &session_id, "Remember that my name is Ada.", "Noted.")?;
    println!("Saved after the first run: {}", first.join(", "));
    let second = ask(&url, &session_id, "What is my name?", "Your name is Ada.")?;
    println!("Saved after the second run: {}", second.join(", "));
    Ok(())
}
