package dev.donutprofit.core;

import dev.donutprofit.core.Profit.*;
import java.util.*;

/** Turns market data plus settings into the table rows of every page. */
public final class Analyzer {
    public record Row(String key, String name, double each, double total, double roi, double cost,
                      Reliability label, String note) {}
    public enum Page { DASHBOARD, AUCTION, CRAFTING, FARMS, BONES, SHOPS, BULK, MINING, SPAWNERS }

    public static Map<Page, List<Row>> run(Config c, Market.Snapshot snap, List<Market.Order> orders,
                                           List<Market.Raw> raws, Map<String, List<String>> tags,
                                           Map<String, List<Double>> history, long now) {
        return run(c, snap, orders, raws, tags, history, now, Map.of());
    }

    public static Map<Page, List<Row>> run(Config c, Market.Snapshot snap, List<Market.Order> orders,
                                           List<Market.Raw> raws, Map<String, List<String>> tags,
                                           Map<String, List<Double>> history, long now,
                                           Map<String, List<Market.Listing>> books) {
        return run(c, snap, orders, raws, tags, history, now, books, Map.of());
    }

    public static Map<Page, List<Row>> run(Config c, Market.Snapshot snap, List<Market.Order> orders,
                                           List<Market.Raw> raws, Map<String, List<String>> tags,
                                           Map<String, List<Double>> history, long now,
                                           Map<String, List<Market.Listing>> books, Map<String, Price> live) {
        Map<Page, List<Row>> pages = new EnumMap<>(Page.class);
        for (Page p : Page.values()) pages.put(p, new ArrayList<>());
        double fee = c.feePercent / 100;
        Set<String> excluded = new HashSet<>();
        for (String s : c.excluded.split(",")) if (!s.isBlank()) excluded.add(Config.id(s));

        Map<String, Price> market = new HashMap<>();
        snap.items().forEach((k, v) -> market.put(k, new Price(v.lowest(), Market.label(v, now - snap.at()))));
        market.putAll(live); // prices the player has just seen in /ah
        for (String s : c.overrides.split(",")) {
            String[] kv = s.split("=");
            if (kv.length != 2) continue;
            try { market.put(Config.id(kv[0]), new Price(Double.parseDouble(kv[1].trim()), Reliability.ESTIMATED)); }
            catch (IllegalArgumentException ignored) { } // bad entry is skipped
        }

        // Undervalued listings and unusual moves, judged against locally recorded history.
        market.forEach((item, price) -> {
            List<Double> h = history.getOrDefault(item, List.of());
            if (h.size() < 7) return;
            List<Double> past = new ArrayList<>(h.subList(0, h.size() - 1));
            Collections.sort(past);
            double median = past.get(past.size() / 2);
            double change = (price.unit() - median) / median * 100;
            if (Math.abs(change) < c.undervaluedPercent) return;
            Market.Item i = snap.items().get(item);
            boolean thin = i == null || i.listings() <= 3;
            if (change < 0) {
                Deal d = Profit.flip(item, price, new Price(median, Reliability.ESTIMATED), c.budget, 1, 1, fee);
                add(pages.get(Page.AUCTION), c, excluded, d, thin ? "cheap, thin market: possible manipulation" : "below usual price");
            } else if (thin) {
                pages.get(Page.AUCTION).add(new Row("spike:" + item, item, price.unit() - median, 0, 0, 0,
                        Reliability.UNRELIABLE, "price spike on few listings"));
            }
        });

        // Buy on the auction house, fill the best open buy order.
        Set<String> done = new HashSet<>();
        for (Market.Order o : orders) {
            Price buy = market.get(o.item());
            if (buy == null || !done.add(o.item())) continue;
            Market.Item i = snap.items().get(o.item());
            long supply = i == null ? c.maxQuantity : Math.min(c.maxQuantity, i.count());
            Price sell = new Price(o.each(), now - snap.at() < 3_600_000L ? Reliability.VERIFIED : Reliability.ESTIMATED);
            Deal d = Profit.flip(o.item(), buy, sell, c.budget, supply, o.open(), fee);
            // Only the cheapest listing price is known, so larger quantities are estimates.
            if (d.quantity() > 1) d = new Deal(d.item(), d.quantity(), d.cost(), d.revenue(),
                    Profit.worst(d.reliability(), Reliability.ESTIMATED));
            add(pages.get(Page.BULK), c, excluded, d, "AH to buy order, qty " + d.quantity());
        }

        List<Recipe> recipes = Market.resolve(raws, tags, market);
        Map<String, Price> costs = Profit.unitCosts(market, recipes);
        Map<String, Row> crafted = new HashMap<>();
        for (Recipe r : recipes) {
            Price sale = market.get(r.output()), batch = Profit.batchCost(r, costs);
            if (sale == null || batch == null || batch.unit() <= 0) continue;
            long n = Math.min(c.maxQuantity / r.outputCount(), (long) (c.budget / batch.unit()));
            Deal d = new Deal(r.output(), n * r.outputCount(), n * batch.unit(), n * r.outputCount() * sale.unit() * (1 - fee),
                    Profit.worst(Reliability.ESTIMATED, Profit.worst(sale.reliability(), batch.reliability())));
            List<Row> one = new ArrayList<>();
            double hours = (double) n * c.craftSeconds / 3600;
            add(one, c, excluded, d, (hours > 0 ? "~" + Math.max(1, Math.round(hours * 60)) + " min, "
                    + Math.round(d.profit() / hours / 1000) + "K/h; " : "") + String.join("+", r.inputs().keySet()));
            for (Row row : one) crafted.merge(row.key(), row, (a, b) -> a.total() >= b.total() ? a : b);
        }
        pages.get(Page.CRAFTING).addAll(crafted.values());

        bones(c, market, pages.get(Page.BONES), fee);
        for (Market.Order o : orders)
            if (o.item().equals("bone") || o.item().equals("bone_meal") || o.item().equals("bone_block"))
                pages.get(Page.BONES).add(new Row("order:" + o.item() + o.each(), o.item() + " buy order", o.each(),
                        o.each() * o.open(), 0, 0, Reliability.ESTIMATED, "open " + o.open()));

        // Where stack listings have been downloaded, show real quantities instead of the single-price guess.
        books.forEach((item, book) -> {
            if (excluded.contains(item) || book.isEmpty()) return;
            Market.Order order = orders.stream().filter(o -> o.item().equals(item)).findFirst().orElse(null);
            Price ask = market.get(item);
            double sell = order != null ? order.each() : ask != null ? ask.unit() : 0;
            if (sell <= 0) return;
            pages.get(Page.BULK).removeIf(r -> r.key().equals(item));
            pages.get(Page.BULK).addAll(Extras.stacks(item, book, sell, order != null ? order.open() : c.maxQuantity, c));
        });

        double boneOrder = orders.stream().filter(o -> o.item().equals("bone")).mapToDouble(Market.Order::each).max().orElse(0);
        pages.get(Page.BONES).addAll(Extras.bonePlan(c, market, boneOrder));

        // Farms sell into the best open buy order when there is one, else at the asking price.
        Map<String, Double> sellAt = new HashMap<>();
        market.forEach((k, v) -> sellAt.put(k, v.unit()));
        Set<String> ordered = new HashSet<>();
        for (Market.Order o : orders) if (ordered.add(o.item())) sellAt.put(o.item(), o.each());
        spawners(c, sellAt, pages.get(Page.SPAWNERS), fee);
        for (String item : List.of("coal", "raw_iron", "raw_gold", "raw_copper", "redstone", "lapis_lazuli", "diamond",
                "emerald", "ancient_debris", "quartz", "amethyst_shard", "obsidian", "sand", "gravel", "oak_log",
                "cobblestone", "clay_ball", "kelp", "sugar_cane")) {
            Double p = sellAt.get(item);
            if (p != null) pages.get(Page.MINING).add(new Row(item, item, p, p * 64 * (1 - fee), 0, 0,
                    Reliability.ESTIMATED, "value of one stack of 64"));
        }
        producers(c, market, sellAt, costs, pages, fee);
        shops(c, market, pages.get(Page.SHOPS), fee);

        List<Row> top = new ArrayList<>();
        for (Page p : List.of(Page.AUCTION, Page.CRAFTING, Page.BULK, Page.SHOPS))
            for (Row r : pages.get(p)) if (r.total() > 0 && r.label() != Reliability.UNRELIABLE && !r.note().equals("cheapest of this stack size")) top.add(r);
        top.sort(Comparator.comparingDouble(Row::total).reversed());
        pages.get(Page.DASHBOARD).addAll(top.subList(0, Math.min(50, top.size())));
        pages.values().forEach(l -> l.sort(Comparator.comparingDouble(Row::total).reversed()));
        List<Row> hourly = new ArrayList<>();
        for (Page p : List.of(Page.FARMS, Page.MINING, Page.SPAWNERS))
            for (Row r : pages.get(p)) if (r.note().startsWith("profit/h") && r.total() > 0) hourly.add(r);
        hourly.sort(Comparator.comparingDouble(Row::total).reversed());
        for (Row r : hourly.subList(0, Math.min(5, hourly.size())))
            pages.get(Page.DASHBOARD).add(new Row(r.key(), r.name(), r.each(), r.total(), r.roi(), r.cost(), r.label(),
                    "PER HOUR farm/spawner"));
        return pages;
    }

    private static void add(List<Row> out, Config c, Set<String> excluded, Deal d, String note) {
        if (d.quantity() <= 0 || d.profit() <= 0 || d.profit() < c.minProfit
                || d.roi() * 100 < c.minRoiPercent || excluded.contains(d.item())) return;
        out.add(new Row(d.item(), d.item(), d.profitPerItem(), d.profit(), d.roi(), d.cost(), d.reliability(), note));
    }

    /** Compares the three ways of getting bone meal, and turning bones into money. */
    private static void bones(Config c, Map<String, Price> m, List<Row> out, double fee) {
        Price bone = m.get("bone"), meal = m.get("bone_meal"), block = m.get("bone_block");
        if (meal != null) out.add(option("buy bone meal", meal.unit(), meal.reliability()));
        if (bone != null) out.add(option("craft meal from bones", bone.unit() / 3, bone.reliability()));
        if (block != null) out.add(option("craft meal from blocks", block.unit() / 9, block.reliability()));
        if (bone != null && meal != null) {
            Deal d = Profit.flip("bones", bone, new Price(meal.unit() * 3, meal.reliability()), c.budget,
                    c.maxQuantity, c.maxQuantity, fee);
            out.add(new Row("bonecraft", "buy bones, sell meal", d.profitPerItem(), d.profit(), d.roi(), d.cost(),
                    Profit.worst(d.reliability(), Reliability.ESTIMATED), d.profit() > 0 ? "profitable" : "loses money"));
        }
    }

    private static Row option(String name, double unit, Reliability r) {
        return new Row(name, name, unit, 0, 0, unit, r, "cost per bone meal");
    }

    private static void spawners(Config c, Map<String, Double> sell, List<Row> out, double fee) {
        Extras.SPAWNERS.forEach((type, drops) -> {
            double h = Extras.spawnerHourly(type, c.spawnerCount, c.spawnerStacks, sell, fee);
            if (h >= 0) out.add(new Row(type, type + " " + c.spawnerCount + "x" + c.spawnerStacks, 0, h, 0, 0,
                    Reliability.ESTIMATED, "profit/h at tested rates"));
        });
        for (Config.SpawnerFarm f : c.spawners) {
            double h = Extras.spawnerHourly(f.type(), f.count(), f.stacks(), sell, fee);
            double start = f.owned() ? 0 : f.costEach() * f.count() * f.stacks();
            out.add(new Row(f.name(), f.name(), 0, Math.max(0, h), h > 0 && start > 0 ? h / start : 0, start,
                    h < 0 ? Reliability.UNRELIABLE : Reliability.ESTIMATED,
                    "profit/h; " + (h < 0 ? "no price" : f.owned() ? "owned" : h > 0
                            ? "payback " + Math.round(start / h * 10) / 10.0 + "h" : "never pays back")));
        }
    }

    private static void producers(Config c, Map<String, Price> m, Map<String, Double> sellAt, Map<String, Price> costs,
                                  Map<Page, List<Row>> pages, double fee) {
        for (Config.Producer p : c.producers) {
            Page page = p.type().equals("MINING") ? Page.MINING : p.type().equals("SPAWNER") ? Page.SPAWNERS : Page.FARMS;
            if (page == Page.FARMS && !c.farmTypes.isBlank() && !c.farmTypes.contains(p.item())) continue;
            Price sale = m.get(p.item());
            if (sale == null) {
                pages.get(page).add(new Row(p.name(), p.name(), 0, 0, 0, p.startup(), Reliability.UNRELIABLE, "no price for " + p.item()));
                continue;
            }
            double materials = 0;
            boolean missing = false;
            for (String part : p.materials().split("\\|")) {
                String[] kv = part.split(":");
                if (kv.length != 2) continue;
                Price cost = costs.get(Config.id(kv[0]));
                if (cost == null) missing = true;
                else try { materials += cost.unit() * Double.parseDouble(kv[1].trim()); }
                catch (NumberFormatException e) { missing = true; }
            }
            double start = p.owned() ? 0 : p.startup() + materials;
            Farm f = new Farm(p.name(), p.perHour(), new Price(sellAt.get(p.item()), sale.reliability()), start, p.upkeep());
            double hourly = f.profitPerHour(fee);
            var payback = f.paybackHours(fee);
            String note = "profit/h; " + (p.owned() ? "owned" : payback.isPresent()
                    ? "payback " + Math.round(payback.getAsDouble() * 10) / 10.0 + "h" : "never pays back")
                    + (missing ? "; some material prices unknown" : "");
            pages.get(page).add(new Row(p.name(), p.name(), sellAt.get(p.item()), hourly, start > 0 ? hourly / start : 0, start,
                    Profit.worst(Reliability.ESTIMATED, sale.reliability()), note));
        }
    }

    /** Shop prices are only what the user typed in; there is no public shop data. */
    private static void shops(Config c, Map<String, Price> m, List<Row> out, double fee) {
        Set<String> items = new TreeSet<>();
        for (Config.Shop s : c.shops) items.add(s.item());
        for (String item : items) {
            Config.Shop low = null, high = null;
            for (Config.Shop s : c.shops) {
                if (!s.item().equals(item)) continue;
                if (s.sells() > 0 && (low == null || s.sells() < low.sells())) low = s;
                if (s.buys() > 0 && (high == null || s.buys() > high.buys())) high = s;
            }
            if (low != null) out.add(new Row("low" + item, item + " cheapest: " + low.name(), low.sells(), 0, 0,
                    low.sells(), Reliability.ESTIMATED, "your recorded price"));
            if (high != null) out.add(new Row("high" + item, item + " pays most: " + high.name(), high.buys(), 0, 0, 0,
                    Reliability.ESTIMATED, low != null ? "gap " + Math.round(high.buys() - low.sells()) : "your recorded price"));
        }
        for (Config.Shop from : c.shops) {
            if (from.sells() <= 0) continue;
            String best = "AH (asking price)";
            Price ah = m.get(from.item());
            double sell = ah == null ? 0 : ah.unit();
            for (Config.Shop to : c.shops)
                if (to.item().equals(from.item()) && to.buys() > sell) { sell = to.buys(); best = to.name(); }
            Deal d = Profit.flip(from.item(), new Price(from.sells(), Reliability.ESTIMATED),
                    new Price(sell, Reliability.ESTIMATED), c.budget, c.maxQuantity, c.maxQuantity, fee);
            out.add(new Row(from.name() + from.item(), from.item() + " @ " + from.name(), d.profitPerItem(), d.profit(),
                    d.roi(), d.cost(), Reliability.ESTIMATED, "sell to " + best
                    + (from.perDay() > 0 ? ", ~" + Math.round(Math.ceil(d.quantity() / from.perDay())) + " days to sell" : "")));
        }
    }
}
