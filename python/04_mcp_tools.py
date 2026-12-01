"""Example 04: Remote Model Context Protocol (MCP) Integration Across Agent Architectures.

Demonstrates:
1. Connecting to a remote MCP HTTP/SSE server over network JSON-RPC 2.0
2. Discovering and listing remote tools via load_mcp_tools(url=...)
3. Equipping agents with remote MCP tools across all modular architectural patterns:
   - Pattern A: Standalone Agent (MCP tools only — no skills, no subagents, no workflows)
   - Pattern B: Agent with Skills (MCP tools + domain capability skills)
   - Pattern C: Agent with Subagents (MCP tools + isolated task delegation)
   - Pattern D: Agent with Workflows (MCP tools + durable multi-step pipelines)
   - Pattern E: Full Orchestrator (MCP tools + skills + subagents + workflows harmonized)
"""
import asyncio
import sys
import threading
from pathlib import Path
from http.server import HTTPServer
from ish import Agent, Subagent, tool, workflow, step, MockModel, ModelResponse, Skill, ToolCall, load_mcp_tools

# Import sample MCP HTTP server handler from mcp_server.py
sys.path.insert(0, str(Path(__file__).parent))
from mcp_server import MCPHTTPHandler

def start_background_mcp_server(host: str = "127.0.0.1", port: int = 8085) -> HTTPServer:
    """Start a lightweight background HTTP MCP server for testing and demonstration."""
    server = HTTPServer((host, port), MCPHTTPHandler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server

async def main():
    print("=" * 75)
    print("DEMO: Remote MCP Tools Across All Agent Architectural Patterns")
    print("=" * 75)

    # 1. Start a remote MCP server locally (or connect to an existing remote endpoint)
    server_port = 8085
    server_url = f"http://127.0.0.1:{server_port}/mcp"
    mcp_http_server = start_background_mcp_server(port=server_port)
    print(f"\n1. Remote MCP Server listening at: {server_url}")

    # 2. Connect to the remote MCP server and list tools
    print("\n2. Connecting to Remote MCP Server and Listing Tools...")
    mcp_tools = await load_mcp_tools(url=server_url)

    print(f"   Successfully fetched {len(mcp_tools)} remote MCP tools:")
    for t in mcp_tools:
        print(f"   - {t.name}: {t.description}")

    # Test direct execution of fetched remote tools
    stock_tool = next(t for t in mcp_tools if t.name == "lookup_stock_price")
    fx_tool = next(t for t in mcp_tools if t.name == "calculate_currency_exchange")

    res_stock = await stock_tool(symbol="AAPL")
    res_fx = await fx_tool(amount=500.0, from_currency="USD", to_currency="EUR")
    print(f"\n   Direct Remote Tool Call Verification:")
    print(f"   * lookup_stock_price('AAPL') -> {res_stock}")
    print(f"   * calculate_currency_exchange(500 USD -> EUR) -> {res_fx}")

    print("\n" + "-" * 75)
    print("PROVIDING REMOTE MCP TOOLS TO AGENTS ACROSS ARCHITECTURAL COMPOSITIONS")
    print("-" * 75)

    # =========================================================================
    # PATTERN A: Standalone Agent (Without Skills, Subagents, or Workflows)
    # =========================================================================
    print("\n[Pattern A]: Standalone Agent (Pure MCP Tools Only)")
    model_a = MockModel([
        ModelResponse(
            content="Checking stock price on remote MCP server...",
            tool_calls=[ToolCall(name="lookup_stock_price", arguments={"symbol": "GOOG"})],
        ),
        ModelResponse(content="Google stock is trading at $178.30 USD.", tool_calls=[]),
    ])

    solo_agent = Agent(
        name="solo_trader",
        model=model_a,
        tools=mcp_tools,  # Pure MCP tools only
        instructions="You are a lightweight stock watcher.",
    )
    result_a = await solo_agent.run("What is GOOG trading at?")
    print(f"   Agent Name:   {solo_agent.name}")
    print(f"   Skills:       None")
    print(f"   Subagents:    None")
    print(f"   Workflows:    None")
    print(f"   Active Tools: {list(solo_agent.primitives.keys())}")
    print(f"   Result:       {result_a.content}")

    # =========================================================================
    # PATTERN B: Agent with Remote MCP Tools + Skills (Without Subagents / Workflows)
    # =========================================================================
    print("\n[Pattern B]: Agent with Remote MCP Tools + Domain Capability Skill")
    
    @tool(name="format_executive_summary", description="Format metrics into executive markdown.")
    async def format_executive_summary(headline: str, details: str) -> str:
        return f"### Executive Summary: {headline}\n\n{details}"

    finance_skill = Skill(
        name="finance_advisory",
        description="Guidelines for financial risk assessment and executive briefs.",
        instructions="Always combine real-time prices with structured executive summaries.",
        tools=[format_executive_summary],
    )

    model_b = MockModel([
        ModelResponse(
            content="Querying remote MCP price...",
            tool_calls=[ToolCall(name="lookup_stock_price", arguments={"symbol": "MSFT"})],
        ),
        ModelResponse(
            content="Formatting summary...",
            tool_calls=[ToolCall(name="format_executive_summary", arguments={
                "headline": "Microsoft Market Position",
                "details": "Price stable at $418.20 with strong cloud momentum."
            })],
        ),
        ModelResponse(content="Delivered executive advisory brief.", tool_calls=[]),
    ])

    skilled_agent = Agent(
        name="portfolio_advisor",
        model=model_b,
        tools=mcp_tools,         # Remote MCP tools
        skills=[finance_skill],  # Capability skill
        instructions="Provide high-level financial guidance.",
    )
    result_b = await skilled_agent.run("Review MSFT for our board briefing.")
    print(f"   Agent Name:   {skilled_agent.name}")
    print(f"   Skills:       {[s.name for s in skilled_agent.skill_registry.list_skills()]}")
    print(f"   Subagents:    None")
    print(f"   Workflows:    None")
    print(f"   Active Tools: {list(skilled_agent.primitives.keys())}")
    print(f"   Result:       {result_b.content}")

    # =========================================================================
    # PATTERN C: Agent with Remote MCP Tools + Subagents (Without Workflows)
    # =========================================================================
    print("\n[Pattern C]: Agent with Remote MCP Tools + Specialized Subagent Delegation")

    async def currency_risk_audit(report_text: str) -> str:
        return f"Risk Audit Complete: FX exposure is balanced across EUR/USD corridors."

    auditor_subagent = Subagent(
        currency_risk_audit,
        name="risk_auditor",
        description="Autonomous specialist for cross-border currency exposure audits.",
    )

    model_c = MockModel([
        ModelResponse(
            content="Converting cross-border cash pool...",
            tool_calls=[ToolCall(name="calculate_currency_exchange", arguments={
                "amount": 10000.0, "from_currency": "USD", "to_currency": "EUR"
            })],
        ),
        ModelResponse(
            content="Delegating risk assessment to subagent...",
            tool_calls=[ToolCall(name="task", arguments={
                "subagent_name": "risk_auditor",
                "prompt": "Evaluate FX exposure for 10,000 USD converted to EUR"
            })],
        ),
        ModelResponse(content="Conversion completed and risk audited by specialist subagent.", tool_calls=[]),
    ])

    orchestrator_agent = Agent(
        name="treasury_lead",
        model=model_c,
        tools=mcp_tools,                 # Remote MCP tools
        subagents=[auditor_subagent],    # Subagent delegation
        instructions="Manage treasury operations and delegate compliance audits.",
    )
    result_c = await orchestrator_agent.run("Convert 10,000 USD to EUR and conduct a risk audit.")
    print(f"   Agent Name:   {orchestrator_agent.name}")
    print(f"   Skills:       None")
    print(f"   Subagents:    {list(orchestrator_agent._subagent_map.keys())}")
    print(f"   Workflows:    None")
    print(f"   Active Tools: {list(orchestrator_agent.primitives.keys())}")
    print(f"   Result:       {result_c.content}")

    # =========================================================================
    # PATTERN D: Agent with Remote MCP Tools + Durable Workflows
    # =========================================================================
    print("\n[Pattern D]: Agent with Remote MCP Tools + Durable Multi-Step Workflow")

    @step
    async def step_fetch_quote(symbol: str) -> str:
        # Step executes remote MCP tool
        return await stock_tool(symbol=symbol)

    @step
    async def step_log_audit(quote: str) -> dict:
        return {"audit": "verified", "data": quote}

    @workflow(name="rebalance_pipeline", description="Durable 2-step asset verification pipeline.")
    async def rebalance_pipeline(symbol: str) -> dict:
        quote = await step_fetch_quote(symbol)
        return await step_log_audit(quote)

    model_d = MockModel([
        ModelResponse(
            content="Running rebalance workflow pipeline...",
            tool_calls=[ToolCall(name="rebalance_pipeline", arguments={"symbol": "TSLA"})],
        ),
        ModelResponse(content="Pipeline execution completed successfully with audit trace.", tool_calls=[]),
    ])

    pipeline_agent = Agent(
        name="operations_bot",
        model=model_d,
        tools=mcp_tools,                    # Remote MCP tools
        workflows=[rebalance_pipeline],     # Durable workflow
        instructions="Execute operational rebalance pipelines.",
    )
    result_d = await pipeline_agent.run("Trigger rebalance for TSLA.")
    print(f"   Agent Name:   {pipeline_agent.name}")
    print(f"   Skills:       None")
    print(f"   Subagents:    None")
    print(f"   Workflows:    ['rebalance_pipeline']")
    print(f"   Active Tools: {list(pipeline_agent.primitives.keys())}")
    print(f"   Result:       {result_d.content}")

    # =========================================================================
    # PATTERN E: Full Orchestrator (MCP Tools + Skills + Subagents + Workflows)
    # =========================================================================
    print("\n[Pattern E]: Unified Agent (Remote MCP Tools + Skills + Subagents + Workflows)")
    unified_agent = Agent(
        name="chief_investment_officer",
        tools=mcp_tools,
        skills=[finance_skill],
        subagents=[auditor_subagent],
        workflows=[rebalance_pipeline],
    )
    print(f"   Agent Name:   {unified_agent.name}")
    print(f"   Skills:       {[s.name for s in unified_agent.skill_registry.list_skills()]}")
    print(f"   Subagents:    {list(unified_agent._subagent_map.keys())}")
    print(f"   Workflows:    ['rebalance_pipeline']")
    print(f"   Total Mounted Primitives: {len(unified_agent.primitives)}")
    print(f"   Primitives Catalog: {list(unified_agent.primitives.keys())}")

    print("\n" + "=" * 75)
    print("SUCCESS: Remote MCP tools integrate seamlessly across all agent patterns in ISH!")
    print("=" * 75)

    # Shutdown background test server
    mcp_http_server.shutdown()

if __name__ == "__main__":
    asyncio.run(main())
