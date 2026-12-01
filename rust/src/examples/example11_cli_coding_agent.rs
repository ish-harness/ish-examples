use std::error::Error;
use std::fs;
use std::io;

use ish_harness::LocalSandbox;
use uuid::Uuid;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 11: Sandboxed Workspace Editing ===");

    let workspace =
        std::env::temp_dir().join(format!("ish_rust_coding_{}", Uuid::new_v4().simple()));
    fs::create_dir_all(&workspace)?;

    fs::write(
        workspace.join("AGENTS.md"),
        "# Coding Guidelines\nAlways verify bug fixes.\n",
    )?;
    fs::write(
        workspace.join("math.rs"),
        "pub fn add(a: i32, b: i32) -> i32 {\n    a - b\n}\n",
    )?;

    let sandbox = LocalSandbox::new(workspace.to_string_lossy().as_ref());
    let rules = sandbox
        .read_file("AGENTS.md", 1, 20)
        .map_err(io::Error::other)?;
    println!("Workspace AGENTS.md:\n{rules}");

    sandbox
        .edit_file("math.rs", "a - b", "a + b")
        .map_err(io::Error::other)?;
    let patched = sandbox
        .read_file("math.rs", 1, 20)
        .map_err(io::Error::other)?;
    println!("Patched math.rs:\n{patched}");

    let _ = fs::remove_dir_all(&workspace);
    Ok(())
}
