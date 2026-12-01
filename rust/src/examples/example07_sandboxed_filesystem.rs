use std::error::Error;
use std::fs;
use std::io;

use ish_harness::LocalSandbox;
use uuid::Uuid;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 07: Sandboxed Virtual Filesystem ===");

    let root = std::env::temp_dir().join(format!("ish_rust_sandbox_{}", Uuid::new_v4().simple()));
    fs::create_dir_all(&root)?;

    let sandbox = LocalSandbox::new(root.to_string_lossy().as_ref());
    sandbox
        .write_file("appsettings.json", r#"{"env":"staging"}"#)
        .map_err(io::Error::other)?;
    let content = sandbox
        .read_file("appsettings.json", 1, 50)
        .map_err(io::Error::other)?;
    println!("Read appsettings.json:\n{content}");

    match sandbox.read_file("../../etc/passwd", 1, 50) {
        Ok(unexpected) => {
            let _ = fs::remove_dir_all(&root);
            return Err(io::Error::other(format!(
                "expected path traversal to fail, got: {unexpected}"
            ))
            .into());
        }
        Err(err) => println!("Blocked traversal attempt: {err}"),
    }

    let _ = fs::remove_dir_all(&root);
    Ok(())
}
