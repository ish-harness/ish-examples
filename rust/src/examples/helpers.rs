//! Small helpers shared by the examples: a scripted host model and its tool-call replies, and canonical
//! JSON output.
use std::collections::VecDeque;
use std::sync::Mutex;

use ish_harness::errors;
use ish_harness::types::{HostModelRequest, ModelResponse, ToolCall};
use ish_harness::ModelChunks;
use serde_json::{json, Map, Value};

/// The arguments a tool, subagent or graph node function receives: a JSON object.
pub type Args = Map<String, Value>;

/// A scripted host model for `Agent::model_handler`: each call to the model returns the next reply.
pub fn scripted(
    replies: impl IntoIterator<Item = ModelResponse>,
) -> impl Fn(HostModelRequest, ModelChunks) -> Result<ModelResponse, errors::Error> + Send + Sync + 'static
{
    let replies = Mutex::new(replies.into_iter().collect::<VecDeque<_>>());
    move |_: HostModelRequest, _: ModelChunks| {
        Ok(replies
            .lock()
            .unwrap()
            .pop_front()
            .expect("the scripted model has no reply left"))
    }
}

/// A JSON object literal as the arguments of a tool call.
pub fn object(value: Value) -> Args {
    match value {
        Value::Object(members) => members,
        _ => Args::new(),
    }
}

/// A scripted model reply that calls one tool.
pub fn tool_call(id: &str, name: &str, arguments: Value) -> ModelResponse {
    ModelResponse::new().tool_calls([ToolCall::new()
        .id(id)
        .name(name)
        .arguments(object(arguments))])
}

/// Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints.
pub fn canonical(value: &Value) -> String {
    fn normalize(value: &Value) -> Value {
        match value {
            Value::Object(map) => {
                let mut keys: Vec<&String> = map.keys().collect();
                keys.sort();
                Value::Object(
                    keys.into_iter()
                        .map(|key| (key.clone(), normalize(&map[key])))
                        .collect(),
                )
            }
            Value::Array(items) => Value::Array(items.iter().map(normalize).collect()),
            Value::Number(number) => match number.as_f64() {
                Some(float) if number.is_f64() && float.fract() == 0.0 && float.abs() < 1e15 => {
                    json!(float as i64)
                }
                _ => value.clone(),
            },
            other => other.clone(),
        }
    }
    serde_json::to_string(&normalize(value)).unwrap_or_default()
}
