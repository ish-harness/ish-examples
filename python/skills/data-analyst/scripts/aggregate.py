"""Aggregation script helper for data analysis."""

def compute_mean(values: list[float]) -> float:
    return sum(values) / len(values) if values else 0.0
