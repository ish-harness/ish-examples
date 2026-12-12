/**
 * Example 03: Progressive Skills in TypeScript
 *
 * Demonstrates progressive Level 1/2/3 skill discovery, markdown parsing,
 * and on-demand activation through the Rust skill engine.
 */

import { IshClient, SkillCatalog } from "ish-harness";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

async function main() {
  console.log("=== ISH TypeScript Progressive Skills ===");

  const ish = new IshClient();
  try {
    const catalog = new SkillCatalog(ish);

    // Resolve relative to this example so it works from the repository root
    // and when invoked from the TypeScript example directory.
    const skillsPath = resolve(dirname(fileURLToPath(import.meta.url)), "../python/skills");
    console.log(`Adding search path: ${skillsPath}`);
    const res = catalog.addSearchPath({ path: skillsPath });
    console.log(`Loaded skills (${res.loaded.length}):`, res.loaded);

    // List all skills (name, description pairs)
    const allSkills = catalog.list();
    console.log("\nAll Available Skills:");
    for (const [name, desc] of allSkills) {
      console.log(` - ${name}: ${desc}`);
    }

    // Search skills with query
    console.log("\nSearching skills for 'code'...");
    const matched = catalog.search({ query: "code", limit: 5 });
    console.log("Matches:", matched);

    // Progressive catalog prompt generation
    const prompt = catalog.getCatalogPrompt({ maxItems: 5 });
    console.log("\nGenerated System Catalog Prompt (Preview):");
    console.log(prompt.slice(0, 150) + "...\n");

    // Activate a skill (Level 2 disclosure)
    if (res.loaded.length > 0) {
      const target = res.loaded[0];
      console.log(`Activating skill: ${target}`);
      const activation = catalog.activate({ name: target, maxActive: 5 });
      console.log(`Active skills: ${activation.active_skills.join(", ")}`);
      console.log(`Instructions preview: "${activation.content.slice(0, 70)}..."`);
    }

    catalog.close();
  } finally {
    ish.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
