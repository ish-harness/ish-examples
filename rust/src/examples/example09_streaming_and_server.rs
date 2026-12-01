use std::error::Error;
use std::io;

use ish_harness::data_plane::protocols::validate_http_server_bind;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 09: Streaming & Server Policy ===");

    validate_http_server_bind("127.0.0.1", true).map_err(io::Error::other)?;
    println!("Bind validation for 127.0.0.1 with auth token: allowed");

    if let Err(err) = validate_http_server_bind("0.0.0.0", false) {
        println!("Non-loopback bind without auth token rejected: {err}");
    }
    Ok(())
}
