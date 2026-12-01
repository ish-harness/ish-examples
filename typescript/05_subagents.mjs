/**
 * Example 05: Isolated Subagents & Async Delegation Fleet in TypeScript
 *
 * Demonstrates:
 * 1. Synchronous isolated subagent task preparation (zero context pollution)
 * 2. AsyncDelegationFleet for non-blocking parallel background workers
 * 3. Polling and completing worker jobs with Rust-backed durability
 */

import { IshClient, SubagentSupport, AsyncDelegationFleet } from "ish-harness";

async function main() {
  console.log("=== ISH TypeScript Subagents & Delegation Fleet ===");

  const ish = new IshClient();
  try {
    // 1. Context isolation & task preparation
    const subSupport = new SubagentSupport(ish);
    const prep = subSupport.prepareTask(
      "Analyze market trends for semiconductors in Q3",
      { macro_context: "Interest rates stable, supply chains normalized" },
      { passByReference: true }
    );
    console.log("1. Prepared Isolated Subagent Task Prompt:");
    console.log(`   "${prep.prompt}"`);

    // 2. Parallel Async Delegation Fleet
    console.log("\n2. Launching Async Delegation Fleet...");
    const fleet = new AsyncDelegationFleet(ish, {
      market_analyst: async (prompt) => {
        await new Promise((r) => setTimeout(r, 100));
        return "Market Analysis: Semiconductor sector growing at 12.4% YoY.";
      },
      risk_analyst: async (prompt) => {
        await new Promise((r) => setTimeout(r, 150));
        return "Risk Analysis: Primary risks are energy costs and raw wafer availability.";
      },
    });

    // Launch worker jobs via tools or direct method
    const tools = fleet.tools();
    const launchTool = tools.find((t) => t.name === "launch_subagent");

    const launchRes1 = await launchTool.execute({
      subagent_name: "market_analyst",
      prompt: "Evaluate demand drivers",
    });
    const launchRes2 = await launchTool.execute({
      subagent_name: "risk_analyst",
      prompt: "Evaluate supply chain threats",
    });
    console.log(launchRes1);
    console.log(launchRes2);

    // Wait for jobs to finish
    await new Promise((r) => setTimeout(r, 250));

    // List all jobs
    const allJobs = fleet.list();
    console.log(`\n3. Fleet Jobs Status (${allJobs.length} jobs):`);
    for (const job of allJobs) {
      console.log(` - [${job.status.toUpperCase()}] ${job.subagent_name} (${job.job_id}): ${job.result ?? job.prompt}`);
    }

    await fleet.close();
    console.log("\nSubagents and Delegation Fleet verified successfully!");
  } finally {
    ish.close();
  }
}

main().catch(console.error);
