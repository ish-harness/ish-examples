from ish import tool

@tool(name="calculate_metrics", description="Compute summary statistics for a list of numerical values.")
async def calculate_metrics(values: list[float]) -> str:
    """Calculate mean, min, and max for metrics."""
    if not values:
        return "No numbers provided."
    mean_val = sum(values) / len(values)
    return f"Summary: Count={len(values)}, Mean={mean_val:.2f}, Min={min(values)}, Max={max(values)}"

tools = [calculate_metrics]
