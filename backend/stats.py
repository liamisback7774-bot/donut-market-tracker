"""Statistics over completed sales. Mirrors mod/src/main/java/dev/donutmarket/core/Stats.java;
both are tested against shared/stats_vectors.json."""

HOUR = 3_600_000
DAY = 24 * HOUR
# range -> (window length, graph bucket size)
RANGES = {
    "1h": (HOUR, 5 * 60_000),
    "6h": (6 * HOUR, 15 * 60_000),
    "12h": (12 * HOUR, 30 * 60_000),
    "24h": (DAY, HOUR),
    "7d": (7 * DAY, 6 * HOUR),
    "30d": (30 * DAY, DAY),
}
RECENT_LIMIT = 100


def weighted_median(sales):
    """Median unit price where every individual item counts once."""
    pairs = sorted((s["total"] / s["quantity"], s["quantity"]) for s in sales)
    total = sum(q for _, q in pairs)
    seen = 0
    for i, (price, quantity) in enumerate(pairs):
        seen += quantity
        if seen * 2 == total and i + 1 < len(pairs):
            return (price + pairs[i + 1][0]) / 2
        if seen * 2 >= total:
            return price
    return None


def summarize(sales):
    if not sales:
        return None
    quantity = sum(s["quantity"] for s in sales)
    revenue = sum(s["total"] for s in sales)
    units = [s["total"] / s["quantity"] for s in sales]
    return {
        "transactions": len(sales),
        "quantity": quantity,
        "revenue": revenue,
        "avg_unit": revenue / quantity,  # weighted by quantity
        "avg_sale": revenue / len(sales),
        "median_unit": weighted_median(sales),
        "low_unit": min(units),
        "high_unit": max(units),
    }


def build_report(sales, item_id, range_name, now):
    """`sales` holds one item's sales covering at least the last two windows."""
    length, bucket = RANGES[range_name]
    start = now - length
    current = [s for s in sales if start < s["sold_at"] <= now]
    previous = [s for s in sales if start - length < s["sold_at"] <= start]
    stats = summarize(current)
    before = summarize(previous)
    previous_avg = before["avg_unit"] if before else None
    change = None
    if stats and previous_avg:
        change = (stats["avg_unit"] - previous_avg) / previous_avg * 100

    grouped = {}
    for s in current:
        grouped.setdefault(s["sold_at"] // bucket * bucket, []).append(s)
    buckets = []
    t = start // bucket * bucket
    while t <= now:
        summary = summarize(grouped.get(t, []))
        buckets.append({
            "t": t,
            "avg_unit": summary["avg_unit"] if summary else None,
            "quantity": summary["quantity"] if summary else 0,
            "transactions": summary["transactions"] if summary else 0,
        })
        t += bucket

    recent = sorted(current, key=lambda s: s["sold_at"], reverse=True)[:RECENT_LIMIT]
    sources = {}
    for s in current:
        sources[s["source"]] = sources.get(s["source"], 0) + 1
    return {
        "item_id": item_id,
        "range": range_name,
        "from": start,
        "to": now,
        "stats": stats,
        "previous_avg_unit": previous_avg,
        "change_pct": change,
        "bucket_ms": bucket,
        "buckets": buckets,
        "recent": [{k: s[k] for k in ("sold_at", "quantity", "total", "source", "approximate", "variant")}
                   for s in recent],
        "sources": sources,
        "approximate_count": sum(1 for s in current if s["approximate"]),
    }
