use ish_harness::{Sandbox, SandboxOptions};
use ish_harness::types::ContainerOptions;
use std::error::Error;

pub fn run() -> Result<(), Box<dyn Error>> {
    // Requires a local Docker or Podman engine.
    let sandbox = Sandbox::new(SandboxOptions::new().container(ContainerOptions::new().image("python:3.12-slim")))?;
    sandbox.write_file("note.txt", "Hello from the container.")?;
    println!("{}", sandbox.read_file("note.txt")?);
    sandbox.close()?;
    Ok(())
}
