package dev.donutprofit.core;

import dev.donutprofit.core.Analyzer.Row;
import dev.donutprofit.core.Profit.Reliability;
import java.util.*;

/** Stack-size comparison, spawner rates and bone order planning. */
public final class Extras {
    /** Drops per minute for one spawner. In-game tests published by donutstats.org, 11 Dec 2026. */
    public static final Map<String, Map<String, Double>> SPAWNERS = new TreeMap<>(Map.of(
            "skeleton", Map.of("bone", 2.0, "arrow", 1.0), "zombie", Map.of("rotten_flesh", 3.0),
            "iron_golem", Map.of("iron_ingot", 2.0), "blaze", Map.of("blaze_powder", 10.0),
            "creeper", Map.of("gunpowder", 4.0), "zombified_piglin", Map.of("gold_nugget", 3.0, "rotten_flesh", 6.0),
            "pig", Map.of("porkchop", 3.0), "cow", Map.of("beef", 3.0)));

    /** Share of full output each spawner keeps in a stack of n (community curve, measured on skeletons). */
    public static double stackEfficiency(int n) {
        double bones = -0.39567 * Math.exp(-0.00134606 * n + 8.24358) + 1505.35;
        return n <= 1 ? 1 : Math.max(0, Math.min(1, bones / (2.0 * n)));
    }

    /** Money per hour from stacks of one spawner type; -1 when no drop has a price. */
    public static double spawnerHourly(String type, int perStack, int stacks, Map<String, Double> sell, double fee) {
        double sum = 0;
        boolean priced = false;
        for (var drop : SPAWNERS.getOrDefault(type, Map.of()).entrySet()) {
            Double p = sell.get(drop.getKey());
            if (p == null) continue;
            priced = true;
            sum += drop.getValue() * 60 * perStack * stacks * stackEfficiency(perStack) * p * (1 - fee);
        }
        return priced ? sum : -1;
    }

    private static String bucket(long count) {
        return count == 1 ? "single" : count < 16 ? "2-15" : count < 64 ? "16-63" : "64+";
    }

    /**
     * Cheapest unit price per stack size, then what buying whole listings below the resale price earns.
     * demand caps the quantity that can actually be sold.
     */
    public static List<Row> stacks(String item, List<Market.Listing> book, double sellEach, long demand, Config c) {
        List<Row> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        double net = sellEach * (1 - c.feePercent / 100), cost = 0;
        long quantity = 0;
        for (Market.Listing l : book) { // sorted by unit price
            if (seen.add(bucket(l.count())))
                out.add(new Row(item + ":" + bucket(l.count()), item + " x" + bucket(l.count()), l.unit(),
                        (net - l.unit()) * l.count(), l.unit() > 0 ? net / l.unit() - 1 : 0, l.price(),
                        Reliability.ESTIMATED, "cheapest of this stack size"));
            if (l.unit() < net && cost + l.price() <= c.budget && quantity + l.count() <= Math.min(c.maxQuantity, demand)) {
                cost += l.price();
                quantity += l.count();
            }
        }
        if (quantity > 0)
            out.add(new Row(item + ":buy", item + " buy " + quantity, (quantity * net - cost) / quantity,
                    quantity * net - cost, cost > 0 ? (quantity * net - cost) / cost : 0, cost,
                    Reliability.ESTIMATED, "whole listings, resell at " + Math.round(sellEach)));
        return out;
    }

    /** What it takes to keep a farm supplied with bone meal for the chosen number of hours. */
    public static List<Row> bonePlan(Config c, Map<String, Profit.Price> m, double bestBoneOrder) {
        List<Row> out = new ArrayList<>();
        long need = (long) Math.ceil(c.boneMealPerHour * c.stockHours);
        if (need <= 0) return out;
        plan(out, m.get("bone_meal"), need, 1, "bone meal");
        plan(out, m.get("bone"), need, 3, "bones");
        plan(out, m.get("bone_block"), need, 9, "bone blocks");
        out.sort(Comparator.comparingDouble(Row::cost));
        if (bestBoneOrder > 0) {
            long bones = (need + 2) / 3;
            out.add(new Row("plan:order", "order " + bones + " bones", bestBoneOrder + 1, 0, 0, bones * (bestBoneOrder + 1),
                    Reliability.ESTIMATED, "1 above best open buy order"));
        }
        return out;
    }

    private static void plan(List<Row> out, Profit.Price p, long need, int meals, String what) {
        if (p == null) return;
        long units = (need + meals - 1) / meals;
        out.add(new Row("plan:" + what, "buy " + units + " " + what, p.unit(), 0, 0, units * p.unit(),
                p.reliability(), "supplies " + need + " bone meal"));
    }
}
