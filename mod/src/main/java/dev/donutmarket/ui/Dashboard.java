package dev.donutmarket.ui;

import dev.donutmarket.core.Config;
import dev.donutmarket.core.Format;
import dev.donutmarket.core.ItemSearch;
import dev.donutmarket.core.MarketService;
import dev.donutmarket.core.Range;
import dev.donutmarket.core.Report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Layout, drawing and input for the market screen. Lives for the whole game session. */
public final class Dashboard {
    private static final int BG = 0xF50D1117, PANEL = 0xFF131922, CARD = 0xFF1B2330, LINE = 0xFF2A3545,
            HOVER = 0xFF232E3F, ACCENT = 0xFF4C9AFF, ACCENT_DIM = 0xFF1D3A5F, TEXT = 0xFFE6EDF3,
            MUTED = 0xFF8B98A9, UP = 0xFF3FB950, DOWN = 0xFFF85149, WARN = 0xFFD29922;
    private static final int KEY_ESCAPE = 256, KEY_ENTER = 257, KEY_BACKSPACE = 259, KEY_DELETE = 261,
            KEY_DOWN = 264, KEY_UP = 265;
    private static final int ROW = 21;

    private enum Tab { PRICE, VOLUME, TRADES }

    private enum Field { SEARCH, URL, TOKEN }

    private record Hit(int x, int y, int w, int h, Runnable action) {
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private final MarketService service;
    private final ItemSearch items;
    private final Supplier<String> clipboard;
    private final List<Hit> hits = new ArrayList<>();

    private String query = "";
    private Field focus = Field.SEARCH;
    private ItemSearch.Entry selected;
    private Range range = Range.H24;
    private Tab tab = Tab.PRICE;
    private boolean allVariants, mine, settings;
    private String draftUrl = "", draftToken = "";
    private int draftRefresh;
    private boolean draftCapture, draftShare, draftOnly;

    private CompletableFuture<MarketService.Result<Report>> pendingReport;
    private CompletableFuture<MarketService.Result<Report.Overview>> pendingOverview;
    private MarketService.Result<Report> report;
    private Map<String, Report.Overview.Entry> overview = Map.of();
    private String error, overviewError;
    private long requestedAt;

    private List<ItemSearch.Entry> results;
    private int listScroll, tradeScroll, listRows = 1, tradeRows = 1;
    private int listRight, contentTop;

    public Dashboard(MarketService service, ItemSearch items, Supplier<String> clipboard) {
        this.service = service;
        this.items = items;
        this.clipboard = clipboard;
    }

    public void open() {
        focus = Field.SEARCH;
        settings = false;
        refresh();
    }

    public void select(String itemId) {
        selected = items.byId(itemId);
        report = null;
        tradeScroll = 0;
        refresh();
    }

    private void setRange(Range r) {
        range = r;
        report = null;
        overview = Map.of();
        results = null;
        tradeScroll = 0;
        refresh();
    }

    private void refresh() {
        requestedAt = System.currentTimeMillis();
        error = null;
        pendingReport = selected == null ? null : service.report(selected.id(), range, allVariants, mine);
        pendingOverview = service.overview(range, allVariants, mine);
        service.flush();
    }

    private void poll() {
        if (pendingReport != null && pendingReport.isDone()) {
            try {
                report = pendingReport.join();
                error = null;
            } catch (RuntimeException e) {
                report = null;
                error = MarketService.message(e);
            }
            pendingReport = null;
        }
        if (pendingOverview != null && pendingOverview.isDone()) {
            try {
                overview = pendingOverview.join().value().items();
                overviewError = null;
            } catch (RuntimeException e) {
                overview = Map.of();
                overviewError = MarketService.message(e);
            }
            results = null;
            pendingOverview = null;
        }
        if (System.currentTimeMillis() - requestedAt > service.config.refreshSeconds * 1000L) refresh();
    }

    private List<ItemSearch.Entry> results() {
        if (results == null) results = items.search(query, overview);
        return results;
    }

    // ---------------------------------------------------------------- drawing

    public void render(Gfx g, int screenW, int screenH, int mouseX, int mouseY) {
        poll();
        hits.clear();
        int w = Math.min(screenW - 8, 760), h = Math.min(screenH - 8, 440);
        int x = (screenW - w) / 2, y = (screenH - h) / 2;
        box(g, x, y, w, h, BG, LINE);
        header(g, x, y, w, mouseX, mouseY);
        footer(g, x, y + h - 13, w);
        int top = y + 19, bottom = y + h - 14;
        contentTop = top;
        if (settings) {
            listRight = x;
            settingsPanel(g, x + 6, top + 4, w - 12, mouseX, mouseY);
            return;
        }
        int side = Math.max(112, Math.min(190, w * 27 / 100));
        listRight = x + side;
        sidebar(g, x + 3, top + 2, side - 5, bottom - top - 3, mouseX, mouseY);
        g.fill(x + side, top, x + side + 1, bottom, LINE);
        main(g, x + side + 5, top + 3, w - side - 9, bottom - top - 4, mouseX, mouseY);
    }

    private void header(Gfx g, int x, int y, int w, int mx, int my) {
        g.fill(x + 1, y + 1, x + w - 1, y + 18, PANEL);
        g.fill(x + 1, y + 18, x + w - 1, y + 19, LINE);
        g.fill(x + 5, y + 5, x + 8, y + 14, ACCENT);
        g.text(fit(g, w > 450 ? "DONUT MARKET TRACKER" : "DONUT MARKET", w - 250), x + 12, y + 6, TEXT);
        int right = x + w - 4;
        right = chipRight(g, "X", right, y + 3, false, mx, my, this::closeRequested);
        right = chipRight(g, "Settings", right, y + 3, settings, mx, my, this::toggleSettings);
        right = chipRight(g, "Refresh", right, y + 3, false, mx, my, this::refresh);
        right = chipRight(g, allVariants ? "All variants" : "Plain items", right, y + 3, allVariants, mx, my, () -> {
            allVariants = !allVariants;
            report = null;
            refresh();
        });
        if (service.remote()) {
            chipRight(g, mine ? "My trades" : "Server", right, y + 3, !mine, mx, my, () -> {
                mine = !mine;
                report = null;
                overview = Map.of();
                refresh();
            });
        } else {
            chipRight(g, "Local", right, y + 3, false, mx, my, this::toggleSettings);
        }
    }

    private Runnable closer = () -> { };

    public void onClose(Runnable action) {
        closer = action;
    }

    private void closeRequested() {
        closer.run();
    }

    private void footer(Gfx g, int x, int y, int w) {
        g.fill(x + 1, y - 1, x + w - 1, y, LINE);
        String text;
        int color = MUTED;
        MarketService.Result<Report> r = report;
        if (service.uploadError() != null) {
            text = "Upload failed (will retry): " + service.uploadError();
            color = WARN;
        } else if (r != null && r.warning() != null) {
            text = "Offline: cached copy from " + Format.dateTime(r.fetchedAt()) + " (" + r.warning() + ")";
            color = WARN;
        } else if (mine || !service.remote()) {
            text = "Only your own chat-confirmed AH trades (" + service.trades.all().size() + " saved). Not the whole market.";
        } else if (r != null && r.value().coverage() != null) {
            Report.Coverage c = r.value().coverage();
            boolean gap = c.lastGapAt() != null && c.lastGapAt() > r.value().from();
            text = "Server data, updated " + Format.time(r.fetchedAt(), 0) + ". Official feed: " + c.collectorState()
                    + (gap ? ". Some sales may be missing" : "");
            if (gap) color = WARN;
        } else {
            text = overviewError != null ? "Server error: " + overviewError : "Server mode";
            if (overviewError != null) color = WARN;
        }
        g.text(fit(g, text, w - 10), x + 5, y + 2, color);
    }

    private void sidebar(Gfx g, int x, int y, int w, int h, int mx, int my) {
        textField(g, x, y, w, Field.SEARCH, query, "Search " + items.size() + " items", false);
        List<ItemSearch.Entry> list = results();
        int top = y + 18;
        listRows = Math.max(1, (y + h - top) / ROW);
        listScroll = Math.max(0, Math.min(listScroll, list.size() - listRows));
        if (list.isEmpty()) g.text("No matching item", x + 3, top + 4, MUTED);
        for (int i = 0; i < listRows && listScroll + i < list.size(); i++) {
            ItemSearch.Entry e = list.get(listScroll + i);
            int ry = top + i * ROW;
            boolean active = e.equals(selected);
            if (active || inside(mx, my, x, ry, w, ROW - 1)) g.fill(x, ry, x + w, ry + ROW - 1, active ? ACCENT_DIM : HOVER);
            if (active) g.fill(x, ry, x + 2, ry + ROW - 1, ACCENT);
            g.item(e.id(), x + 4, ry + 2);
            g.text(fit(g, e.name(), w - 28), x + 24, ry + 2, TEXT);
            Report.Overview.Entry m = overview.get(e.id());
            if (m == null) {
                g.text("no sales", x + 24, ry + 11, 0xFF566273);
            } else {
                String price = Format.money(m.avgUnit());
                g.text(price, x + 24, ry + 11, MUTED);
                if (m.changePct() != null) {
                    g.text(arrow(m.changePct()), x + 27 + g.width(price), ry + 11, m.changePct() >= 0 ? UP : DOWN);
                }
            }
            hits.add(new Hit(x, ry, w, ROW - 1, () -> select(e.id())));
        }
        if (list.size() > listRows) {
            int track = listRows * ROW;
            int thumb = Math.max(8, track * listRows / list.size());
            int ty = top + (track - thumb) * listScroll / (list.size() - listRows);
            g.fill(x + w - 2, ty, x + w, ty + thumb, LINE);
        }
    }

    private void main(Gfx g, int x, int y, int w, int h, int mx, int my) {
        if (selected == null) {
            centered(g, "Choose an item to see completed sales", x, y + h / 2 - 16, w, TEXT);
            centered(g, fit(g, "DonutSMP's official API has been off since 29 Sep 2026,", w), x, y + h / 2, w, MUTED);
            centered(g, fit(g, "so data comes from confirmed trades only.", w), x, y + h / 2 + 11, w, MUTED);
            return;
        }
        Report data = report == null ? null : report.value();
        g.item(selected.id(), x, y);
        String change = data == null || data.changePct() == null ? ""
                : arrow(data.changePct()) + " " + Format.percent(data.changePct());
        g.text(fit(g, selected.name(), w - 26 - g.width(change)), x + 21, y + 4, TEXT);
        if (!change.isEmpty()) g.text(change, x + w - g.width(change), y + 4, data.changePct() >= 0 ? UP : DOWN);

        int cx = x;
        for (Range r : Range.values()) cx = chip(g, r.id.toUpperCase(), cx, y + 19, r == range, mx, my, () -> setRange(r));

        int cardsTop = y + 36;
        cards(g, x, cardsTop, w, data);
        int tabsTop = cardsTop + 52;
        int tx = x;
        for (Tab t : Tab.values()) {
            String label = t == Tab.PRICE ? "Price" : t == Tab.VOLUME ? "Volume" : "Recent sales";
            tx = chip(g, label, tx, tabsTop, t == tab, mx, my, () -> tab = t);
        }
        String note = note(data);
        if (note != null && w - (tx - x) > 40) {
            String shown = fit(g, note, w - (tx - x) - 4);
            g.text(shown, x + w - g.width(shown), tabsTop + 3, WARN);
        }

        int py = tabsTop + 16, ph = y + h - py;
        box(g, x, py, w, ph, PANEL, LINE);
        if (data == null) {
            String message = error != null ? error : "Loading...";
            centered(g, fit(g, message, w - 8), x, py + ph / 2 - 4, w, error != null ? DOWN : MUTED);
        } else if (data.stats() == null) {
            centered(g, fit(g, "No completed sales recorded in this window", w - 8), x, py + ph / 2 - 10, w, TEXT);
            String hint = mine || !service.remote() ? "Your AH buys and sales are recorded as they happen"
                    : "Nothing has been collected or reported for it";
            centered(g, fit(g, hint, w - 8), x, py + ph / 2 + 2, w, MUTED);
        } else if (tab == Tab.TRADES) {
            trades(g, x + 4, py + 4, w - 8, ph - 8, data);
        } else {
            chart(g, x + 4, py + 5, w - 8, ph - 9, data, mx, my);
        }
    }

    private String note(Report data) {
        if (data == null || data.stats() == null) return null;
        if (data.coverage() != null && data.coverage().firstSale() != null && data.coverage().firstSale() > data.from()) {
            return "Partial: since " + Format.dateTime(data.coverage().firstSale());
        }
        if (data.stats().transactions() < 5) return "Low sample";
        if (data.approximateCount() > 0) return data.approximateCount() + " rounded prices";
        return null;
    }

    private void cards(Gfx g, int x, int y, int w, Report data) {
        Report.Summary s = data == null ? null : data.stats();
        String[] labels = {"Avg / item", "Median / item", "Lowest / item", "Highest / item",
                "Items sold", "Sales", "Revenue", "Avg / sale"};
        String[] shortLabels = {"Avg / item", "Median", "Lowest", "Highest", "Items sold", "Sales", "Revenue", "Avg / sale"};
        String[] values = s == null ? null : new String[]{
                Format.money(s.avgUnit()), Format.money(s.medianUnit()), Format.money(s.lowUnit()),
                Format.money(s.highUnit()), Format.count(s.quantity()), Format.count(s.transactions()),
                Format.money(s.revenue()), Format.money(s.avgSale())};
        for (int i = 0; i < 8; i++) {
            int col = i % 4;
            int left = x + col * (w + 3) / 4, right = x + (col + 1) * (w + 3) / 4 - 3;
            int top = y + (i / 4) * 25;
            box(g, left, top, right - left, 23, CARD, i == 0 ? ACCENT : LINE);
            String label = g.width(labels[i]) <= right - left - 6 ? labels[i] : shortLabels[i];
            g.text(fit(g, label, right - left - 6), left + 4, top + 3, MUTED);
            g.text(fit(g, values == null ? "-" : values[i], right - left - 6), left + 4, top + 13, i == 0 ? ACCENT : TEXT);
        }
    }

    private void chart(Gfx g, int x, int y, int w, int h, Report data, int mx, int my) {
        List<Report.Bucket> buckets = data.buckets();
        boolean price = tab == Tab.PRICE;
        double min = Double.MAX_VALUE, max = 0;
        for (Report.Bucket b : buckets) {
            if (price && b.avgUnit() != null) {
                min = Math.min(min, b.avgUnit());
                max = Math.max(max, b.avgUnit());
            } else if (!price) {
                max = Math.max(max, b.quantity());
            }
        }
        if (price) {
            double pad = max > min ? (max - min) * 0.1 : Math.max(max * 0.05, 1);
            min = Math.max(0, min - pad);
            max += pad;
        } else {
            min = 0;
            max = Math.max(max, 1);
        }
        int left = x + 38, pw = w - 40, ph = h - 12;
        if (pw < 20 || ph < 16) return;
        for (int i = 0; i <= 2; i++) {
            int gy = y + i * (ph - 1) / 2;
            double v = max - i * (max - min) / 2;
            g.fill(left, gy, left + pw, gy + 1, LINE);
            g.text(price ? Format.money(v) : Format.compact(v), x, Math.max(y, gy - 4), MUTED);
        }
        int n = buckets.size();
        double step = (double) pw / n;
        int lastX = -1, lastY = -1;
        for (int i = 0; i < n; i++) {
            Report.Bucket b = buckets.get(i);
            int bx = left + (int) ((i + 0.5) * step);
            if (!price) {
                if (b.quantity() > 0) {
                    int bar = Math.max(1, (int) Math.round(b.quantity() / max * (ph - 1)));
                    int half = Math.max(1, (int) (step * 0.35));
                    g.fill(bx - half, y + ph - bar, bx + half, y + ph, ACCENT);
                }
            } else if (b.avgUnit() != null) {
                int by = y + (int) Math.round((max - b.avgUnit()) / (max - min) * (ph - 1));
                if (lastX >= 0) line(g, lastX, lastY, bx, by, ACCENT);
                g.fill(bx - 1, by - 1, bx + 2, by + 2, TEXT);
                lastX = bx;
                lastY = by;
            } else {
                lastX = -1; // nothing sold: leave a gap rather than inventing a price
            }
        }
        long span = data.to() - data.from();
        String first = Format.time(data.from(), span), mid = Format.time(data.from() + span / 2, span),
                last = Format.time(data.to(), span);
        g.text(first, left, y + h - 8, MUTED);
        g.text(mid, left + pw / 2 - g.width(mid) / 2, y + h - 8, MUTED);
        g.text(last, left + pw - g.width(last), y + h - 8, MUTED);

        if (inside(mx, my, left, y, pw, ph)) {
            int i = Math.max(0, Math.min(n - 1, (int) ((mx - left) / step)));
            Report.Bucket b = buckets.get(i);
            int bx = left + (int) ((i + 0.5) * step);
            g.fill(bx, y, bx + 1, y + ph, 0x66E6EDF3);
            String a = Format.dateTime(b.t());
            String c = b.avgUnit() == null ? "No sales" : Format.money(b.avgUnit()) + " / item";
            String d = b.quantity() + " items, " + b.transactions() + " sales";
            int tw = Math.max(g.width(a), Math.max(g.width(c), g.width(d))) + 8;
            int tipX = bx + 6 + tw > left + pw ? bx - 6 - tw : bx + 6;
            box(g, tipX, y + 2, tw, 33, 0xFA0D1117, ACCENT);
            g.text(a, tipX + 4, y + 5, MUTED);
            g.text(c, tipX + 4, y + 15, TEXT);
            g.text(d, tipX + 4, y + 25, MUTED);
        }
    }

    private void line(Gfx g, int x0, int y0, int x1, int y1, int color) {
        int prev = y0;
        for (int px = x0 + 1; px <= x1; px++) {
            int py = y0 + (y1 - y0) * (px - x0) / Math.max(1, x1 - x0);
            g.fill(px, Math.min(prev, py), px + 1, Math.max(prev, py) + 1, color);
            prev = py;
        }
    }

    private void trades(Gfx g, int x, int y, int w, int h, Report data) {
        int[] cols = {0, w * 30 / 100, w * 44 / 100, w * 63 / 100, w * 82 / 100};
        String[] head = {"Time", "Qty", "Total", "Each", "Source"};
        for (int i = 0; i < head.length; i++) g.text(head[i], x + cols[i], y, MUTED);
        g.fill(x, y + 10, x + w, y + 11, LINE);
        List<Report.Sale> sales = data.recent();
        tradeRows = Math.max(1, (h - 13) / 11);
        tradeScroll = Math.max(0, Math.min(tradeScroll, sales.size() - tradeRows));
        g.clip(x, y + 12, x + w, y + h);
        for (int i = 0; i < tradeRows && tradeScroll + i < sales.size(); i++) {
            Report.Sale s = sales.get(tradeScroll + i);
            int ry = y + 14 + i * 11;
            String mark = s.approximate() ? "~" : "";
            g.text(fit(g, Format.dateTime(s.soldAt()), cols[1] - 3), x + cols[0], ry, TEXT);
            g.text(Format.count(s.quantity()), x + cols[1], ry, TEXT);
            g.text(mark + Format.money(s.total()), x + cols[2], ry, TEXT);
            g.text(mark + Format.money(s.total() / s.quantity()), x + cols[3], ry, TEXT);
            g.text(fit(g, s.source(), w - cols[4]), x + cols[4], ry, MUTED);
        }
        g.unclip();
    }

    // ---------------------------------------------------------------- settings

    private void toggleSettings() {
        settings = !settings;
        if (settings) {
            Config c = service.config;
            draftUrl = c.apiUrl;
            draftToken = c.ingestToken;
            draftRefresh = c.refreshSeconds;
            draftCapture = c.captureChat;
            draftShare = c.shareTrades;
            draftOnly = c.onlyOnDonutSmp;
            focus = Field.URL;
        } else {
            focus = Field.SEARCH;
        }
    }

    private void settingsPanel(Gfx g, int x, int y, int w, int mx, int my) {
        int fw = w - 92;
        g.text("Server URL (empty = local mode: only your own trades)", x, y, MUTED);
        textField(g, x, y + 10, fw, Field.URL, draftUrl, "https://your-server.example", false);
        fieldButtons(g, x + fw + 4, y + 11, mx, my, Field.URL);
        g.text("Upload token (from the server's INGEST_TOKENS)", x, y + 30, MUTED);
        textField(g, x, y + 40, fw, Field.TOKEN, draftToken, "needed only to share trades", true);
        fieldButtons(g, x + fw + 4, y + 41, mx, my, Field.TOKEN);

        int cy = y + 64;
        g.text("Refresh every " + draftRefresh + "s", x, cy + 3, TEXT);
        int bx = chip(g, "-15", x + 110, cy, false, mx, my, () -> draftRefresh = Math.max(15, draftRefresh - 15));
        chip(g, "+15", bx, cy, false, mx, my, () -> draftRefresh = Math.min(3600, draftRefresh + 15));
        toggle(g, "Record my AH trades from chat", draftCapture, x, cy + 18, mx, my, () -> draftCapture = !draftCapture);
        toggle(g, "Upload my trades (sends your in-game name)", draftShare, x, cy + 34, mx, my, () -> draftShare = !draftShare);
        toggle(g, "Record only on donutsmp.net", draftOnly, x, cy + 50, mx, my, () -> draftOnly = !draftOnly);
        int sx = chip(g, "Save", x, cy + 70, true, mx, my, this::saveSettings);
        chip(g, "Cancel", sx, cy + 70, false, mx, my, this::toggleSettings);
    }

    private void fieldButtons(Gfx g, int x, int y, int mx, int my, Field field) {
        int next = chip(g, "Paste", x, y, false, mx, my, () -> {
            focus = field;
            type(clipboard.get());
        });
        chip(g, "Clear", next, y, false, mx, my, () -> {
            focus = field;
            if (field == Field.URL) draftUrl = "";
            else draftToken = "";
        });
    }

    private void toggle(Gfx g, String label, boolean on, int x, int y, int mx, int my, Runnable action) {
        int next = chip(g, on ? "ON " : "OFF", x, y, on, mx, my, action);
        g.text(label, next + 3, y + 3, TEXT);
    }

    private void saveSettings() {
        Config c = service.config;
        c.apiUrl = draftUrl;
        c.ingestToken = draftToken;
        c.refreshSeconds = draftRefresh;
        c.captureChat = draftCapture;
        c.shareTrades = draftShare;
        c.onlyOnDonutSmp = draftOnly;
        service.saveConfig();
        mine = false;
        report = null;
        overview = Map.of();
        toggleSettings();
        refresh();
    }

    // ---------------------------------------------------------------- input

    public boolean mouseClicked(double mx, double my) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            if (hits.get(i).contains(mx, my)) {
                hits.get(i).action().run();
                return true;
            }
        }
        return false;
    }

    public boolean mouseScrolled(double mx, double my, double amount) {
        int delta = amount > 0 ? -1 : amount < 0 ? 1 : 0;
        if (!settings && my >= contentTop && mx < listRight) listScroll = Math.max(0, listScroll + delta * 2);
        else if (tab == Tab.TRADES) tradeScroll = Math.max(0, tradeScroll + delta * 3);
        return true;
    }

    /** @return false to let the screen handle the key (Escape closes it). */
    public boolean keyPressed(int key) {
        if (key == KEY_ESCAPE) {
            if (!settings) return false;
            toggleSettings();
            return true;
        }
        if (key == KEY_BACKSPACE) {
            String s = fieldValue();
            if (!s.isEmpty()) setField(s.substring(0, s.offsetByCodePoints(s.length(), -1)));
            return true;
        }
        if (key == KEY_DELETE) {
            setField("");
            return true;
        }
        if (!settings && (key == KEY_UP || key == KEY_DOWN || key == KEY_ENTER) && !results().isEmpty()) {
            List<ItemSearch.Entry> list = results();
            int i = list.indexOf(selected);
            i = key == KEY_ENTER ? 0 : Math.max(0, Math.min(list.size() - 1, i + (key == KEY_UP ? -1 : 1)));
            select(list.get(i).id());
            if (i < listScroll) listScroll = i;
            if (i >= listScroll + listRows) listScroll = i - listRows + 1;
            return true;
        }
        return false;
    }

    public void charTyped(String s) {
        type(s);
    }

    private void type(String s) {
        if (s == null) return;
        String clean = s.replaceAll("[\\p{Cntrl}§]", "");
        String next = fieldValue() + clean;
        if (next.length() <= (focus == Field.SEARCH ? 40 : 200)) setField(next);
    }

    private String fieldValue() {
        return switch (focus) {
            case SEARCH -> query;
            case URL -> draftUrl;
            case TOKEN -> draftToken;
        };
    }

    private void setField(String value) {
        switch (focus) {
            case SEARCH -> {
                query = value;
                results = null;
                listScroll = 0;
            }
            case URL -> draftUrl = value;
            case TOKEN -> draftToken = value;
        }
    }

    // ---------------------------------------------------------------- widgets

    private void textField(Gfx g, int x, int y, int w, Field field, String value, String hint, boolean secret) {
        box(g, x, y, w, 15, CARD, focus == field ? ACCENT : LINE);
        String shown = secret ? "*".repeat(value.length()) : value;
        while (!shown.isEmpty() && g.width(shown) > w - 14) shown = shown.substring(1);
        if (value.isEmpty()) g.text(fit(g, hint, w - 10), x + 5, y + 4, MUTED);
        else g.text(shown, x + 5, y + 4, TEXT);
        if (focus == field && System.currentTimeMillis() / 500 % 2 == 0) {
            int cx = x + 5 + g.width(shown);
            g.fill(cx, y + 3, cx + 1, y + 12, TEXT);
        }
        hits.add(new Hit(x, y, w, 15, () -> focus = field));
    }

    private int chip(Gfx g, String label, int x, int y, boolean active, int mx, int my, Runnable action) {
        int w = g.width(label) + 10;
        boolean hover = inside(mx, my, x, y, w, 13);
        box(g, x, y, w, 13, active ? ACCENT_DIM : hover ? HOVER : CARD, active ? ACCENT : LINE);
        g.text(label, x + 5, y + 3, active || hover ? TEXT : MUTED);
        hits.add(new Hit(x, y, w, 13, action));
        return x + w + 3;
    }

    private int chipRight(Gfx g, String label, int right, int y, boolean active, int mx, int my, Runnable action) {
        int left = right - g.width(label) - 10;
        chip(g, label, left, y, active, mx, my, action);
        return left - 3;
    }

    private static void box(Gfx g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x, y, x + w, y + h, border);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
    }

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static void centered(Gfx g, String s, int x, int y, int w, int color) {
        g.text(s, x + (w - g.width(s)) / 2, y, color);
    }

    private static String arrow(double change) {
        return change > 0 ? "▲" : change < 0 ? "▼" : "=";
    }

    private static String fit(Gfx g, String s, int max) {
        if (g.width(s) <= max) return s;
        while (!s.isEmpty() && g.width(s + "..") > max) s = s.substring(0, s.length() - 1);
        return s.isEmpty() ? "" : s + "..";
    }
}
