package dev.donutprofit.core;

import java.util.*;

/** Pure calculations. No Minecraft classes, no network, no account access. */
public final class Profit {
    /** Ordered best to worst, so the worst input decides a result's label. */
    public enum Reliability { VERIFIED, ESTIMATED, UNRELIABLE }

    public static Reliability worst(Reliability a, Reliability b) { return a.compareTo(b) >= 0 ? a : b; }

    public record Price(double unit, Reliability reliability) {
        public Price { if (!Double.isFinite(unit) || unit < 0) throw new IllegalArgumentException("bad price: " + unit); }
    }

    public record Recipe(String output, int outputCount, Map<String, Integer> inputs) {
        public Recipe { if (outputCount < 1 || inputs.isEmpty()) throw new IllegalArgumentException("bad recipe"); }
    }

    /** ROI is a fraction: 0.25 means 25%. */
    public record Deal(String item, long quantity, double cost, double revenue, Reliability reliability) {
        public double profit() { return revenue - cost; }
        public double profitPerItem() { return quantity == 0 ? 0 : profit() / quantity; }
        public double roi() { return cost == 0 ? 0 : profit() / cost; }
    }

    /**
     * Buy at one price, sell at another. demand caps how many can be sold
     * (for example the unfilled size of a buy order). feeRate is taken from revenue.
     */
    public static Deal flip(String item, Price buy, Price sell, double budget,
                            long maxQuantity, long demand, double feeRate) {
        long affordable = buy.unit() == 0 ? maxQuantity : (long) Math.floor(budget / buy.unit());
        long q = Math.max(0, Math.min(affordable, Math.min(maxQuantity, demand)));
        return new Deal(item, q, q * buy.unit(), q * sell.unit() * (1 - feeRate),
                worst(buy.reliability(), sell.reliability()));
    }

    /** Cheapest way to obtain one unit, either bought or crafted through any depth of recipes. */
    public static Optional<Price> cheapest(String item, Map<String, Price> market, List<Recipe> recipes) {
        return cheapest(item, market, recipes, new HashSet<>());
    }

    private static Optional<Price> cheapest(String item, Map<String, Price> market,
                                            List<Recipe> recipes, Set<String> path) {
        Price best = market.get(item);
        if (path.add(item)) { // skips loops such as ingot -> block -> ingot
            for (Recipe r : recipes) {
                if (!r.output().equals(item)) continue;
                Price crafted = craftCost(r, market, recipes, path).orElse(null);
                if (crafted != null && (best == null || crafted.unit() < best.unit())) best = crafted;
            }
            path.remove(item);
        }
        return Optional.ofNullable(best);
    }

    private static Optional<Price> craftCost(Recipe r, Map<String, Price> market,
                                             List<Recipe> recipes, Set<String> path) {
        double total = 0;
        Reliability label = Reliability.VERIFIED;
        for (var in : r.inputs().entrySet()) {
            Price p = cheapest(in.getKey(), market, recipes, path).orElse(null);
            if (p == null) return Optional.empty(); // unknown price: never guess
            total += p.unit() * in.getValue();
            label = worst(label, p.reliability());
        }
        return Optional.of(new Price(total / r.outputCount(), label));
    }

    /** Profit from crafting whole batches. Unit costs assume enough supply at the listed price. */
    public static Optional<Deal> craft(Recipe r, Map<String, Price> market, List<Recipe> recipes,
                                       Price sale, double budget, long maxOutput, double feeRate) {
        Set<String> path = new HashSet<>();
        path.add(r.output());
        return craftCost(r, market, recipes, path).map(unit -> {
            double batchCost = unit.unit() * r.outputCount();
            long batches = maxOutput / r.outputCount();
            if (batchCost > 0) batches = Math.min(batches, (long) Math.floor(budget / batchCost));
            long q = Math.max(0, batches) * r.outputCount();
            return new Deal(r.output(), q, q * unit.unit(), q * sale.unit() * (1 - feeRate),
                    worst(unit.reliability(), sale.reliability()));
        });
    }

    /** Cheapest unit cost of every item, buying or crafting. Repeats until chains settle. */
    public static Map<String, Price> unitCosts(Map<String, Price> market, List<Recipe> recipes) {
        Map<String, Price> cost = new HashMap<>(market);
        for (int pass = 0; pass < 8; pass++) {
            boolean changed = false;
            for (Recipe r : recipes) {
                Price made = batchCost(r, cost);
                if (made == null) continue;
                double unit = made.unit() / r.outputCount();
                Price old = cost.get(r.output());
                if (old == null || unit < old.unit() - 1e-6) {
                    cost.put(r.output(), new Price(unit, made.reliability()));
                    changed = true;
                }
            }
            if (!changed) break;
        }
        return cost;
    }

    /** Cost of one batch, or null if any ingredient has no known price. */
    public static Price batchCost(Recipe r, Map<String, Price> cost) {
        double total = 0;
        Reliability label = Reliability.VERIFIED;
        for (var in : r.inputs().entrySet()) {
            Price p = cost.get(in.getKey());
            if (p == null) return null;
            total += p.unit() * in.getValue();
            label = worst(label, p.reliability());
        }
        return new Price(total, label);
    }

    public record Farm(String name, double itemsPerHour, Price sale, double startupCost, double upkeepPerHour) {
        public double profitPerHour(double feeRate) { return itemsPerHour * sale.unit() * (1 - feeRate) - upkeepPerHour; }
        /** Empty when the farm never pays itself back. */
        public OptionalDouble paybackHours(double feeRate) {
            double p = profitPerHour(feeRate);
            return p > 0 ? OptionalDouble.of(startupCost / p) : OptionalDouble.empty();
        }
    }

    public static List<Deal> rank(Collection<Deal> deals, double minProfit, double minRoi, Set<String> excluded) {
        return deals.stream()
                .filter(d -> d.quantity() > 0 && d.profit() > 0 && d.profit() >= minProfit && d.roi() >= minRoi)
                .filter(d -> !excluded.contains(d.item()))
                .sorted(Comparator.comparingDouble(Deal::profit).reversed())
                .toList();
    }
}
