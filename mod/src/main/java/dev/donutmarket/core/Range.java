package dev.donutmarket.core;

/** Time filters and the graph bucket size used for each. Mirrors backend/stats.py. */
public enum Range {
    H1("1h", 3_600_000L, 300_000L), H6("6h", 21_600_000L, 900_000L), H12("12h", 43_200_000L, 1_800_000L),
    H24("24h", 86_400_000L, 3_600_000L), D7("7d", 604_800_000L, 21_600_000L), D30("30d", 2_592_000_000L, 86_400_000L);

    public final String id;
    public final long lengthMs;
    public final long bucketMs;

    Range(String id, long lengthMs, long bucketMs) {
        this.id = id;
        this.lengthMs = lengthMs;
        this.bucketMs = bucketMs;
    }

    public static Range of(String id) {
        for (Range r : values()) if (r.id.equals(id)) return r;
        throw new IllegalArgumentException("unknown range " + id);
    }
}
