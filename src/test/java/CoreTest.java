import dev.donutprofit.core.Profit;
import dev.donutprofit.core.Profit.*;
import dev.donutprofit.core.Guards;
import java.time.*;
import java.util.*;

public class CoreTest {
    static int passed;
    static void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); passed++; }
    static Price p(double v) { return new Price(v, Reliability.VERIFIED); }

    public static void main(String[] args) {
        // All prices here are made-up test values, not market data.
        Deal f = Profit.flip("x", p(100), p(150), 1000, 64, 7, 0.10);
        check(f.quantity() == 7 && Math.abs(f.profit() - 245) < 1e-9, "flip demand + fee");
        check(Profit.flip("x", p(100), p(150), 50, 64, 64, 0).quantity() == 0, "unaffordable");

        Recipe meal = new Recipe("bone_meal", 3, Map.of("bone", 1));
        var market = new HashMap<String, Price>(Map.of("bone", p(30), "bone_meal", p(12)));
        check(Profit.cheapest("bone_meal", market, List.of(meal)).orElseThrow().unit() == 10, "crafting beats buying");
        market.put("bone", p(45));
        check(Profit.cheapest("bone_meal", market, List.of(meal)).orElseThrow().unit() == 12, "buying beats crafting");

        Recipe block = new Recipe("block", 1, Map.of("ingot", 9));
        Recipe ingot = new Recipe("ingot", 9, Map.of("block", 1));
        check(Profit.cheapest("ingot", Map.of(), List.of(block, ingot)).isEmpty(), "loop, unknown price");
        check(Profit.cheapest("block", Map.of("ingot", p(2)), List.of(block, ingot)).orElseThrow().unit() == 18, "loop ok");

        Deal c = Profit.craft(meal, Map.of("bone", new Price(30, Reliability.ESTIMATED)), List.of(meal),
                p(20), 100, 1000, 0).orElseThrow();
        check(c.quantity() == 9 && c.profit() == 90, "whole batches within budget");
        check(c.reliability() == Reliability.ESTIMATED, "label propagates");

        Farm farm = new Farm("t", 100, p(10), 5000, 500);
        check(farm.paybackHours(0).getAsDouble() == 10, "payback");
        check(new Farm("bad", 1, p(1), 5, 50).paybackHours(0).isEmpty(), "never pays back");
        check(Profit.rank(List.of(f, c), 100, 0, Set.of()).equals(List.of(f)), "min profit filter");

        Instant t = Instant.parse("2026-01-01T00:00:00Z");
        var budget = new Guards.RequestBudget(2, 3, List.of());
        check(budget.tryAcquire(t) && budget.tryAcquire(t) && !budget.tryAcquire(t), "per minute");
        check(budget.tryAcquire(t.plusSeconds(61)) && !budget.tryAcquire(t.plusSeconds(200)), "per month");
        check(budget.tryAcquire(t.plus(Duration.ofDays(31))), "window rolls");
        var cool = new Guards.Cooldown(Duration.ofMinutes(10));
        check(cool.allow("a", t) && !cool.allow("a", t.plusSeconds(599)) && cool.allow("a", t.plusSeconds(600)), "cooldown");
        // Parser and analyzer, field names as used by public Donut API clients; values are made up.
        var snap = dev.donutprofit.core.Market.items("{\"snapshot\":{\"at\":1796000000000},\"items\":[{\"item\":\"bone\",\"lowest_unit_price\":30,\"listings\":9,\"total_count\":500},{\"item\":\"bone_meal\",\"lowest_unit_price\":20,\"listings\":9,\"total_count\":500}]}");
        var orders = dev.donutprofit.core.Market.orders("{\"orders\":[{\"item\":\"bone\",\"price_each\":50,\"wanted\":100,\"delivered\":40}]}");
        check(orders.get(0).open() == 60, "open order size");
        var raw = dev.donutprofit.core.Market.recipe("{\"type\":\"minecraft:crafting_shapeless\",\"ingredients\":[\"minecraft:bone\"],\"result\":{\"id\":\"minecraft:bone_meal\",\"count\":3}}").orElseThrow();
        var cfg = new dev.donutprofit.core.Config();
        cfg.feePercent = 0;
        cfg.producers.add(new dev.donutprofit.core.Config.Producer("MINING", "m", "bone", 100, 0, 0, true, ""));
        var pages = dev.donutprofit.core.Analyzer.run(cfg, snap, orders, List.of(raw), Map.of(), Map.of(), 1796000000000L);
        check(pages.get(dev.donutprofit.core.Analyzer.Page.BULK).get(0).total() == 1200, "AH to order");
        check(pages.get(dev.donutprofit.core.Analyzer.Page.CRAFTING).get(0).key().equals("bone_meal"), "auto craft");
        check(pages.get(dev.donutprofit.core.Analyzer.Page.MINING).get(0).total() == 5000, "mining sells into buy order");
        check(Profit.unitCosts(Map.of("ingot", p(2)), List.of(block, ingot)).get("block").unit() == 18, "solver loop");
        var book = dev.donutprofit.core.Market.listings("{\"listings\":[{\"unit_price\":10,\"count\":64,\"price\":640},{\"unit_price\":40,\"count\":1,\"price\":40},{\"unit_price\":90,\"count\":1,\"price\":90}]}");
        var set = new dev.donutprofit.core.Config();
        set.feePercent = 0;
        var st = dev.donutprofit.core.Extras.stacks("x", book, 50, 1000, set);
        var buy = st.get(st.size() - 1);
        check(buy.cost() == 680 && buy.total() == 65 * 50 - 680, "walks listings, skips dear ones");
        check(dev.donutprofit.core.Extras.stackEfficiency(1) == 1, "single spawner");
        check(Math.abs(dev.donutprofit.core.Extras.stackEfficiency(500) - 0.728) < 0.01, "stack curve matches published table");
        check(dev.donutprofit.core.Extras.spawnerHourly("skeleton", 1, 1, Map.of("bone", 10.0, "arrow", 1.0), 0) == 1260, "skeleton hourly");
        set.boneMealPerHour = 100; set.stockHours = 3;
        var plan = dev.donutprofit.core.Extras.bonePlan(set, Map.of("bone", p(30), "bone_meal", p(20)), 25);
        check(plan.get(0).name().equals("buy 100 bones") && plan.get(0).cost() == 3000, "cheapest supply");
        check(dev.donutprofit.core.Market.server("{\"donutsmp\":[{\"online\":true,\"players_online\":5}]}").orElseThrow().players() == 5, "status");
        var shopCfg = new dev.donutprofit.core.Config();
        shopCfg.shops.add(new dev.donutprofit.core.Config.Shop("A", "bone", 10, 0, 100));
        shopCfg.shops.add(new dev.donutprofit.core.Config.Shop("B", "bone", 0, 40, 0));
        var shopRows = dev.donutprofit.core.Analyzer.run(shopCfg, snap, orders, List.of(), Map.of(), Map.of(), 1796000000000L)
                .get(dev.donutprofit.core.Analyzer.Page.SHOPS);
        check(shopRows.size() == 3 && shopRows.get(0).note().contains("days to sell"), "shops");
        var reader = new dev.donutprofit.core.MenuReader();
        check(dev.donutprofit.core.MenuReader.auctionPrice(List.of("Boots", "§fPrice: §a$81.6k", "Worth: $15")).getAsDouble() == 81600, "ah tooltip");
        var seen = dev.donutprofit.core.MenuReader.order("bone", List.of("$ 335 each", "2/1.5k Delivered")).orElseThrow();
        check(seen.each() == 335 && seen.open() == 1498, "order tooltip");
        check(dev.donutprofit.core.MenuReader.order("bone", List.of("Bone", "Worth: $5")).isEmpty(), "not an order");
        reader.sawAuction("bone", 5, 1796000000000L);
        check(reader.livePrices(snap, 1796000000000L).get("bone").unit() == 5, "live price used");
        reader.sawOrder(seen, 1796000000000L);
        check(reader.mergeOrders(orders, 1796000000000L, 1796000000000L).get(0).each() == 335, "live order first");
        check(reader.livePrices(snap, 1796000000000L + 11 * 60_000).isEmpty(), "sighting expires");
        if (args.length > 0) {
            try {
                var real = dev.donutprofit.core.Market.orders(java.nio.file.Files.readString(java.nio.file.Path.of(args[0])));
                check(!real.isEmpty(), "saved real orders parse");
                System.out.println(real.size() + " open orders read from saved API data");
            } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        }
        System.out.println(passed + " checks passed");
    }
}
