package dev.donutprofit;

import dev.donutprofit.core.*;
import dev.donutprofit.core.Analyzer.Page;
import dev.donutprofit.core.Analyzer.Row;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class ProfitScreen extends Screen {
    private static final String[] NAV = {"Dashboard", "Auction House", "Crafting", "Farms", "Bone Orders",
            "Player Shops", "Bulk Trading", "Mining", "Spawners", "Settings"};
    private static final String[] COLS = {"Item", "Each", "Total", "ROI", "Cost"};
    private static final int LEFT = 90, TOP = 52, LINE = 11;
    private static int page, sort = 2, offset;
    private static boolean ascending;
    private static String search = "";
    private final Map<String, EditBox> fields = new LinkedHashMap<>();
    private EditBox entry;
    private String message = "";

    ProfitScreen() { super(Component.literal("Donut Profit")); }

    @Override
    public boolean isPauseScreen() { return false; }

    private boolean settings() { return page == NAV.length - 1; }

    private String producerType() { return page == 3 ? "FARM" : page == 7 ? "MINING" : page == 8 ? "SPAWNER" : null; }

    private int column(int i) {
        double[] at = {0, .32, .45, .58, .67, .79};
        return LEFT + (int) (at[i] * (width - LEFT - 8));
    }

    private int visibleRows() { return Math.max(1, (height - TOP - 90) / LINE); }

    @Override
    protected void init() {
        fields.clear();
        entry = null;
        for (int i = 0; i < NAV.length; i++) {
            int target = i;
            addRenderableWidget(Button.builder(Component.literal(NAV[i]), b -> { page = target; offset = 0; message = ""; rebuildWidgets(); })
                    .bounds(4, 24 + i * 19, 80, 18).build());
        }
        if (settings()) { initSettings(); return; }
        EditBox box = new EditBox(font, LEFT, 20, 140, 16, Component.literal("Search"));
        box.setValue(search);
        box.setResponder(v -> { search = v; offset = 0; });
        addRenderableWidget(box);
        for (int i = 0; i < COLS.length; i++) {
            int col = i;
            addRenderableWidget(Button.builder(Component.literal(COLS[i]), b -> {
                ascending = sort == col && !ascending;
                sort = col;
            }).bounds(column(i), 38, column(i + 1) - column(i) - 2, 13).build());
        }
        if (page == 6) button("Check stacks", LEFT + 144, 19, 80, () -> {
            if (!search.isBlank()) DonutProfitClient.market.checkStacks(Config.id(search),
                    () -> minecraft.execute(() -> { DonutProfitClient.recompute(); offset = 0; }));
        });
        button("<", width - 56, height - 20, 24, () -> offset = Math.max(0, offset - visibleRows()));
        button(">", width - 28, height - 20, 24, () -> { if (offset + visibleRows() < rows().size()) offset += visibleRows(); });
        if (producerType() != null || page == 5) {
            entry = new EditBox(font, LEFT, height - 20, width - LEFT - 150, 16, Component.literal("Add entry"));
            entry.setMaxLength(200);
            addRenderableWidget(entry);
            button("Add/remove", width - 144, height - 20, 82, this::submit);
        }
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, w, 18).build());
    }

    private void field(String label, String value) {
        int i = fields.size(), third = (width - LEFT - 8) / 3;
        EditBox box = new EditBox(font, LEFT + (i % 3) * third, 34 + (i / 3) * 30, third - 6, 16, Component.literal(label));
        box.setMaxLength(1000);
        box.setValue(value);
        fields.put(label, box);
        addRenderableWidget(box);
    }

    private void initSettings() {
        Config c = DonutProfitClient.market.config;
        field("Budget", plain(c.budget));
        field("Minimum profit", plain(c.minProfit));
        field("Max quantity", String.valueOf(c.maxQuantity));
        field("Minimum ROI %", plain(c.minRoiPercent));
        field("Sale fee %", plain(c.feePercent));
        field("Background minutes (20+)", String.valueOf(c.refreshMinutes));
        field("Notify above profit", plain(c.notifyProfit));
        field("Price change alert %", plain(c.priceChangePercent));
        field("Undervalued %", plain(c.undervaluedPercent));
        field("Alert cooldown (min)", String.valueOf(c.cooldownMinutes));
        field("Excluded items (a,b)", c.excluded);
        field("Farm items shown (a,b)", c.farmTypes);
        field("Price overrides (item=1)", c.overrides);
        field("Seconds per craft", plain(c.craftSeconds));
        field("Farm bone meal/hour", plain(c.boneMealPerHour));
        field("Hours to stock", plain(c.stockHours));
        field("Spawners per stack", String.valueOf(c.spawnerCount));
        field("Spawner stacks", String.valueOf(c.spawnerStacks));
        button("Alerts: " + (c.notifications ? "on" : "off"), LEFT, height - 22, 80,
                () -> { c.notifications = !c.notifications; DonutProfitClient.market.save(); rebuildWidgets(); });
        button("Save", LEFT + 86, height - 22, 60, this::saveSettings);
    }

    private static String plain(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d); }

    private double value(String label) {
        double v = Double.parseDouble(fields.get(label).getValue().replace(",", "").trim());
        if (!(v >= 0)) throw new NumberFormatException();
        return v;
    }

    private void saveSettings() {
        Config c = DonutProfitClient.market.config;
        try {
            c.budget = value("Budget");
            c.minProfit = value("Minimum profit");
            c.maxQuantity = (long) value("Max quantity");
            c.minRoiPercent = value("Minimum ROI %");
            c.feePercent = Math.min(100, value("Sale fee %"));
            c.refreshMinutes = (int) Math.max(20, value("Background minutes (20+)"));
            c.notifyProfit = value("Notify above profit");
            c.priceChangePercent = value("Price change alert %");
            c.undervaluedPercent = value("Undervalued %");
            c.cooldownMinutes = (int) value("Alert cooldown (min)");
            c.excluded = fields.get("Excluded items (a,b)").getValue();
            c.farmTypes = fields.get("Farm items shown (a,b)").getValue();
            c.overrides = fields.get("Price overrides (item=1)").getValue();
            c.craftSeconds = value("Seconds per craft");
            c.boneMealPerHour = value("Farm bone meal/hour");
            c.stockHours = value("Hours to stock");
            c.spawnerCount = (int) Math.max(1, value("Spawners per stack"));
            c.spawnerStacks = (int) Math.max(1, value("Spawner stacks"));
            DonutProfitClient.market.save();
            DonutProfitClient.recompute();
            message = "Saved";
        } catch (NumberFormatException e) {
            message = "Use plain numbers, e.g. 440000000";
        }
    }

    /** Adds "name,..." or removes with "-name". */
    private void submit() {
        Config c = DonutProfitClient.market.config;
        String text = entry.getValue().trim();
        String type = producerType();
        try {
            if (text.startsWith("-")) {
                String name = text.substring(1).trim();
                if (page == 8) c.spawners.removeIf(f -> f.name().equals(name));
                else if (type != null) c.producers.removeIf(p -> p.name().equals(name) && p.type().equals(type));
                else c.shops.removeIf(s -> s.name().equals(name));
            } else {
                String[] v = text.split(",");
                if (page == 8) {
                    if (!Extras.SPAWNERS.containsKey(Config.id(v[1]))) throw new IllegalArgumentException("type");
                    c.spawners.add(new Config.SpawnerFarm(v[0].trim(), Config.id(v[1]), Integer.parseInt(v[2].trim()),
                            Integer.parseInt(v[3].trim()), Double.parseDouble(v[4].trim()), v.length > 5 && v[5].trim().startsWith("y")));
                }
                else if (type != null) c.producers.add(new Config.Producer(type, v[0].trim(), Config.id(v[1]),
                        Double.parseDouble(v[2].trim()), Double.parseDouble(v[3].trim()), Double.parseDouble(v[4].trim()),
                        v.length > 5 && v[5].trim().startsWith("y"), v.length > 6 ? v[6].trim() : ""));
                else c.shops.add(new Config.Shop(v[0].trim(), Config.id(v[1]),
                        Double.parseDouble(v[2].trim()), Double.parseDouble(v[3].trim()),
                        v.length > 4 ? Double.parseDouble(v[4].trim()) : 0));
            }
            entry.setValue("");
            message = "";
            DonutProfitClient.market.save();
            DonutProfitClient.recompute();
        } catch (RuntimeException e) {
            message = "Format not understood";
        }
    }

    private List<Row> rows() {
        Comparator<Row> order = switch (sort) {
            case 0 -> Comparator.comparing(Row::name);
            case 1 -> Comparator.comparingDouble(Row::each);
            case 3 -> Comparator.comparingDouble(Row::roi);
            case 4 -> Comparator.comparingDouble(Row::cost);
            default -> Comparator.comparingDouble(Row::total);
        };
        String q = search.toLowerCase(Locale.ROOT);
        return DonutProfitClient.pages.getOrDefault(Page.values()[page], List.of()).stream()
                .filter(r -> r.name().replace('_', ' ').contains(q.replace('_', ' '))).sorted(ascending ? order : order.reversed()).toList();
    }

    static String money(double v) {
        double a = Math.abs(v);
        String sign = v < 0 ? "-$" : "$";
        if (a >= 1e9) return sign + String.format(Locale.ROOT, "%.2fB", a / 1e9);
        if (a >= 1e6) return sign + String.format(Locale.ROOT, "%.2fM", a / 1e6);
        if (a >= 1e3) return sign + String.format(Locale.ROOT, "%.1fK", a / 1e3);
        return sign + String.format(Locale.ROOT, "%.0f", a);
    }

    private void text(GuiGraphicsExtractor g, String s, int x, int y, int color, int max) {
        g.text(font, font.plainSubstrByWidth(s, Math.max(0, max)), x, y, color);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        g.fill(0, 0, width, height, 0xF0101217);
        g.fill(0, 0, 88, height, 0xFF171A21);
        super.extractRenderState(g, mouseX, mouseY, tick);
        MarketService m = DonutProfitClient.market;
        text(g, "Donut Profit", 8, 8, 0xFFFFB347, 80);
        long at = m.snapshot.at();
        String age = at == 0 ? "never" : (System.currentTimeMillis() - at) / 60000 + " min ago";
        text(g, NAV[page] + "  |  market data: " + age
                + (m.checkedAt > 0 ? "  |  checked " + (System.currentTimeMillis() - m.checkedAt) / 1000 + "s ago" : "")
                + "  |  " + m.requestsLeft() + " requests left  |  " + m.status, LEFT, 7, 0xFF9AA4B2, width - LEFT - 4);
        if (settings()) {
            int i = 0, third = (width - LEFT - 8) / 3;
            for (String label : fields.keySet()) {
                text(g, label, LEFT + (i % 3) * third, 24 + (i / 3) * 30, 0xFF9AA4B2, third - 4);
                i++;
            }
            text(g, message, LEFT + 154, height - 17, 0xFFFFB347, width);
            return;
        }
        List<Row> rows = rows();
        if (page == 0) {
            double best = rows.stream().filter(r -> !r.note().startsWith("PER HOUR")).mapToDouble(Row::total).max().orElse(0);
            Market.Server s = m.server;
            text(g, "Best deal " + money(best) + " | " + m.snapshot.items().size() + " items | server "
                    + (s == null ? "unknown" : s.online() ? "online, " + s.players() : "offline"),
                    LEFT + 146, 24, 0xFF7CE38B, width - LEFT - 150);
        }
        if (offset >= rows.size()) offset = 0;
        int y = TOP + 2;
        for (Row r : rows.subList(offset, Math.min(rows.size(), offset + visibleRows()))) {
            int w = column(1) - column(0) - 4;
            text(g, r.name(), column(0), y, 0xFFE6E9EF, w);
            text(g, money(r.each()), column(1), y, 0xFFE6E9EF, column(2) - column(1));
            text(g, money(r.total()), column(2), y, r.total() >= 0 ? 0xFF7CE38B : 0xFFFF7B72, column(3) - column(2));
            text(g, Math.round(r.roi() * 100) + "%", column(3), y, 0xFFE6E9EF, column(4) - column(3));
            text(g, money(r.cost()), column(4), y, 0xFFE6E9EF, column(5) - column(4));
            int color = switch (r.label()) { case VERIFIED -> 0xFF7CE38B; case ESTIMATED -> 0xFFFFD166; default -> 0xFFFF7B72; };
            text(g, r.label() + " " + r.note(), column(5), y, color, width - column(5) - 4);
            y += LINE;
        }
        if (rows.isEmpty()) text(g, "Nothing to show yet.", LEFT, TOP + 4, 0xFF9AA4B2, width);
        if (entry != null) text(g, page == 8 ? "name,type,per stack,stacks,cost each,owned y/n  (-name removes)" : producerType() != null ? "name,item,per hour,startup,upkeep,owned y/n,materials  (-name removes)"
                : "shop,item,shop sells at,shop buys at,sold per day  (-shop removes)", LEFT, height - 31, 0xFF9AA4B2, width - LEFT);
        text(g, message, LEFT, height - 42, 0xFFFF7B72, width);
        if (!search.isBlank()) graph(g, m.history.get(Config.id(search)));
    }

    private void graph(GuiGraphicsExtractor g, List<Double> h) {
        if (h == null || h.size() < 2) return;
        double min = Collections.min(h), max = Collections.max(h);
        int base = height - 24, tall = 40, w = width - LEFT - 70;
        g.fill(LEFT, base - tall - 2, LEFT + w, base + 2, 0xFF1D212A);
        for (int x = 0; x < w; x += 2) {
            double v = h.get(x * (h.size() - 1) / w);
            int y = base - (int) ((v - min) / Math.max(1, max - min) * tall);
            g.fill(LEFT + x, y - 1, LEFT + x + 2, y + 1, 0xFF58A6FF);
        }
        text(g, money(min) + " - " + money(max), LEFT + 3, base - tall, 0xFF9AA4B2, w);
    }
}
