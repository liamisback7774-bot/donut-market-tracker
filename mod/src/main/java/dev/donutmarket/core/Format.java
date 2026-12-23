package dev.donutmarket.core;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class Format {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ROOT);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ROOT);

    private Format() {
    }

    /** 950, 1.25K, 440K, 7.7M, 2.1B */
    public static String compact(double v) {
        String[] units = {"", "K", "M", "B", "T"};
        int u = 0;
        while (Math.abs(v) >= 999.995 && u < units.length - 1) {
            v /= 1000;
            u++;
        }
        String s = String.format(Locale.ROOT, Math.abs(v) >= 100 ? "%.1f" : "%.2f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + units[u];
    }

    public static String money(double v) {
        return "$" + compact(v);
    }

    public static String count(long v) {
        return String.format(Locale.ROOT, "%,d", v);
    }

    public static String percent(double v) {
        return String.format(Locale.ROOT, "%+.1f%%", v);
    }

    public static String time(long ms, long spanMs) {
        DateTimeFormatter f = spanMs <= 86_400_000L ? CLOCK : DATE;
        return f.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    public static String dateTime(long ms) {
        return FULL.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }
}
