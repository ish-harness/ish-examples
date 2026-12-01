use std::error::Error;

use ish_harness::SkillCatalog;

use crate::examples::resolve_skills_dir;

pub fn run() -> Result<(), Box<dyn Error>> {
    println!("=== Example 03: Progressive Skills ===");

    let catalog = SkillCatalog::new();
    if let Some(skills_dir) = resolve_skills_dir() {
        let dir_str = skills_dir.to_string_lossy().into_owned();
        let (loaded, diagnostics) = catalog.add_search_path(&dir_str);
        println!("Loaded skills from {dir_str}: {loaded:?}");
        if !diagnostics.is_empty() {
            println!("Skill diagnostics: {diagnostics:?}");
        }
    } else {
        catalog.register(
            "code-review",
            "Review code diffs for correctness",
            "# Code Review\nCheck invariants and tests.",
        );
        println!("Registered inline fallback skill: code-review");
    }

    let entries = catalog.list();
    println!("Total Skills Registered: {}", entries.len());

    let prompt = catalog.get_catalog_prompt(5);
    let preview: String = prompt.chars().take(220).collect();
    if prompt.chars().count() > 220 {
        println!("Catalog Prompt Preview:\n{preview}...");
    } else {
        println!("Catalog Prompt Preview:\n{preview}");
    }
    Ok(())
}
