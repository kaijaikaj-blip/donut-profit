package dev.donutprofit.core;

import java.util.*;

/** Everything the user can change. Saved as JSON. */
public class Config {
    public double budget = 440_000_000, minProfit = 1000, minRoiPercent = 1, feePercent = 2;
    public double craftSeconds = 3, boneMealPerHour = 0, stockHours = 8;
    public int spawnerCount = 1, spawnerStacks = 1;
    public List<SpawnerFarm> spawners = new ArrayList<>();
    public long maxQuantity = 2304;
    public int refreshMinutes = 30, cooldownMinutes = 30;
    public double notifyProfit = 1_000_000, priceChangePercent = 25, undervaluedPercent = 20;
    public boolean notifications = true;
    public String excluded = "", farmTypes = "", overrides = "";
    public List<Producer> producers = new ArrayList<>();
    public List<Shop> shops = new ArrayList<>();

    /** type is FARM, MINING or SPAWNER. materials looks like hopper:64|chest:10 */
    public record Producer(String type, String name, String item, double perHour, double startup,
                           double upkeep, boolean owned, String materials) {}
    /** A price of 0 means the shop does not sell (or buy) the item. */
    public record Shop(String name, String item, double sells, double buys, double perDay) {}
    public record SpawnerFarm(String name, String type, int count, int stacks, double costEach, boolean owned) {}

    public static String id(String s) {
        return s.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "").replace(' ', '_');
    }
}
