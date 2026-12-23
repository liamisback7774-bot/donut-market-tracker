package dev.donutmarket.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Autocomplete over every item the game knows. */
public final class ItemSearch {
    public record Entry(String id, String name, int maxStack) {
    }

    private final List<Entry> entries;

    public ItemSearch(List<Entry> entries) {
        // Some items share one display name (music discs, smithing templates). Name those after
        // their id so the list is unambiguous and chat can never be matched to the wrong one.
        Map<String, Long> names = entries.stream()
                .collect(Collectors.groupingBy(Entry::name, Collectors.counting()));
        this.entries = entries.stream()
                .map(e -> names.get(e.name()) == 1 ? e : new Entry(e.id(), titleCase(e.id()), e.maxStack()))
                .sorted(Comparator.comparing(Entry::name)).toList();
    }

    public List<Entry> all() {
        return entries;
    }

    private static String titleCase(String id) {
        StringBuilder out = new StringBuilder();
        for (String word : id.substring(id.indexOf(':') + 1).split("_")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    public int size() {
        return entries.size();
    }

    public Entry byId(String id) {
        for (Entry e : entries) if (e.id().equals(id)) return e;
        return null;
    }

    /**
     * Best matches first: exact, prefix, word prefix, substring, then letters in order.
     * With an empty query, items with sales data come first, busiest first.
     */
    public List<Entry> search(String query, Map<String, Report.Overview.Entry> market) {
        String q = query.trim().toLowerCase(Locale.ROOT).replace('_', ' ');
        Comparator<Entry> busiest = Comparator.comparingInt((Entry e) -> {
            Report.Overview.Entry m = market.get(e.id());
            return m == null ? 0 : m.transactions();
        }).reversed();
        if (q.isEmpty()) return entries.stream().sorted(busiest).toList();
        record Hit(Entry entry, int rank) {
        }
        List<Hit> hits = new ArrayList<>();
        for (Entry e : entries) {
            String name = e.name().toLowerCase(Locale.ROOT);
            String id = e.id().substring(e.id().indexOf(':') + 1).replace('_', ' ');
            int rank = Math.min(rank(name, q), rank(id, q));
            if (rank < 5) hits.add(new Hit(e, rank));
        }
        hits.sort(Comparator.comparingInt(Hit::rank).thenComparing(Hit::entry, busiest)
                .thenComparingInt(h -> h.entry().name().length()));
        return hits.stream().map(Hit::entry).toList();
    }

    private static int rank(String text, String q) {
        if (text.equals(q)) return 0;
        if (text.startsWith(q)) return 1;
        if (text.contains(" " + q)) return 2;
        if (text.contains(q)) return 3;
        if (q.length() < 3) return 5;
        int i = 0;
        for (int j = 0; j < text.length() && i < q.length(); j++) if (text.charAt(j) == q.charAt(i)) i++;
        return i == q.length() ? 4 : 5;
    }
}
