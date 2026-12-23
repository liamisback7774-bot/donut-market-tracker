package dev.donutmarket.core;

import java.util.List;
import java.util.Map;

/** Statistics for one item and time range. Same JSON shape as the backend (snake_case). */
public record Report(String itemId, String range, long from, long to, Summary stats, Double previousAvgUnit,
                     Double changePct, long bucketMs, List<Bucket> buckets, List<Sale> recent,
                     Map<String, Integer> sources, int approximateCount, Coverage coverage) {

    public record Summary(int transactions, long quantity, double revenue, double avgUnit, double avgSale,
                          double medianUnit, double lowUnit, double highUnit) {
    }

    /** avgUnit is null when nothing sold in the bucket; graphs leave a gap. */
    public record Bucket(long t, Double avgUnit, long quantity, int transactions) {
    }

    public record Sale(long soldAt, long quantity, double total, String source, boolean approximate, String variant) {
    }

    public record Coverage(Long firstSale, Long lastSale, String collectorState, Long collectorLastSuccess,
                           long possibleGaps, Long lastGapAt) {
    }

    public record Overview(String range, Map<String, Entry> items) {
        public record Entry(double avgUnit, Double changePct, long quantity, int transactions) {
        }
    }
}
