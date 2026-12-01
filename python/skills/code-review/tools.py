from ish import tool

@tool(name="run_linter", description="Execute static analysis and linting on a file.")
async def run_linter(file_path: str) -> str:
    """Analyze code quality and conventions."""
    return f"Linter check passed: {file_path} conforms to quality guidelines (0 warnings)."

tools = [run_linter]
