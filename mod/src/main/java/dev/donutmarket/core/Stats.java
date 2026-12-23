package dev.donutmarket.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Local statistics over the player's own trades. Mirrors backend/stats.py. */
public final class Stats {
    private static final int RECENT_LIMIT = 100;

    private Stats() {
    }

    public static Report report(List<Trade> all, String itemId, Range range, long now) {
        long start = now - range.lengthMs;
        List<Trade> current = new ArrayList<>();
        List<Trade> previous = new ArrayList<>();
        Long first = null, last = null;
        for (Trade t : all) {
            if (!t.itemId().equals(itemId)) continue;
            first = first == null ? t.soldAt() : Math.min(first, t.soldAt());
            last = last == null ? t.soldAt() : Math.max(last, t.soldAt());
            if (t.soldAt() > start && t.soldAt() <= now) current.add(t);
            else if (t.soldAt() > start - range.lengthMs && t.soldAt() <= start) previous.add(t);
        }
        Report.Summary stats = summarize(current);
        Report.Summary before = summarize(previous);
        Double previousAvg = before == null ? null : before.avgUnit();
        Double change = stats == null || previousAvg == null ? null : (stats.avgUnit() - previousAvg) / previousAvg * 100;

        Map<Long, List<Trade>> grouped = new HashMap<>();
        for (Trade t : current) {
            grouped.computeIfAbsent(Math.floorDiv(t.soldAt(), range.bucketMs) * range.bucketMs, k -> new ArrayList<>()).add(t);
        }
        List<Report.Bucket> buckets = new ArrayList<>();
        for (long t = Math.floorDiv(start, range.bucketMs) * range.bucketMs; t <= now; t += range.bucketMs) {
            Report.Summary s = summarize(grouped.getOrDefault(t, List.of()));
            buckets.add(s == null ? new Report.Bucket(t, null, 0, 0)
                    : new Report.Bucket(t, s.avgUnit(), s.quantity(), s.transactions()));
        }
        List<Report.Sale> recent = current.stream()
                .sorted(Comparator.comparingLong(Trade::soldAt).reversed())
                .limit(RECENT_LIMIT)
                .map(t -> new Report.Sale(t.soldAt(), t.quantity(), t.total(), "player", t.approximate(), "unknown"))
                .toList();
        int approximate = (int) current.stream().filter(Trade::approximate).count();
        return new Report(itemId, range.id, start, now, stats, previousAvg, change, range.bucketMs, buckets, recent,
                current.isEmpty() ? Map.of() : Map.of("player", current.size()), approximate,
                new Report.Coverage(first, last, "local", null, 0, null));
    }

    static Report.Summary summarize(List<Trade> sales) {
        if (sales.isEmpty()) return null;
        long quantity = 0;
        double revenue = 0, low = Double.MAX_VALUE, high = 0;
        for (Trade t : sales) {
            quantity += t.quantity();
            revenue += t.total();
            double unit = t.total() / t.quantity();
            low = Math.min(low, unit);
            high = Math.max(high, unit);
        }
        return new Report.Summary(sales.size(), quantity, revenue, revenue / quantity, revenue / sales.size(),
                weightedMedian(sales, quantity), low, high);
    }

    /** Median unit price where every individual item counts once. */
    private static double weightedMedian(List<Trade> sales, long total) {
        List<Trade> sorted = sales.stream().sorted(Comparator.comparingDouble(t -> t.total() / t.quantity())).toList();
        long seen = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Trade t = sorted.get(i);
            seen += t.quantity();
            double unit = t.total() / t.quantity();
            if (seen * 2 == total && i + 1 < sorted.size()) {
                Trade next = sorted.get(i + 1);
                return (unit + next.total() / next.quantity()) / 2;
            }
            if (seen * 2 >= total) return unit;
        }
        throw new IllegalStateException("unreachable");
    }

    public static Report.Overview overview(List<Trade> all, Range range, long now) {
        Map<String, Report.Overview.Entry> items = new HashMap<>();
        for (String id : all.stream().map(Trade::itemId).distinct().toList()) {
            Report r = report(all, id, range, now);
            if (r.stats() != null) {
                items.put(id, new Report.Overview.Entry(r.stats().avgUnit(), r.changePct(),
                        r.stats().quantity(), r.stats().transactions()));
            }
        }
        return new Report.Overview(range.id, items);
    }
}
