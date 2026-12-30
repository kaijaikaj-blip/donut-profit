package dev.donutprofit.core;

import com.google.gson.*;
import dev.donutprofit.core.Profit.*;
import java.util.*;

/** Parses Donut API answers and vanilla recipe files. */
public final class Market {
    public record Item(double lowest, long listings, long count, boolean searched) {}
    public record Order(String item, double each, long open) {}
    public record Snapshot(long at, Map<String, Item> items) {}

    private static double num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
    }

    private static long at(JsonObject root) {
        JsonElement s = root.get("snapshot");
        if (s == null || !s.isJsonObject()) return 0;
        long v = (long) num(s.getAsJsonObject(), "at");
        return v < 1_000_000_000_000L ? v * 1000 : v;
    }

    public static Snapshot items(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        Map<String, Item> out = new HashMap<>();
        for (JsonElement e : root.getAsJsonArray("items")) {
            JsonObject o = e.getAsJsonObject();
            double p = num(o, "lowest_unit_price");
            if (p > 0) out.put(Config.id(o.get("item").getAsString()), new Item(p, (long) num(o, "listings"),
                    (long) num(o, "total_count"), num(o, "priced_at") > 0));
        }
        return new Snapshot(at(root), out);
    }

    public static List<Order> orders(String json) {
        List<Order> out = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("orders")) {
            JsonObject o = e.getAsJsonObject();
            long open = (long) (num(o, "wanted") - num(o, "delivered"));
            if (open > 0 && num(o, "price_each") > 0)
                out.add(new Order(Config.id(o.get("item").getAsString()), num(o, "price_each"), open));
        }
        out.sort(Comparator.comparingDouble(Order::each).reversed());
        return out;
    }

    public static Reliability label(Item i, long ageMillis) {
        if (ageMillis > 6 * 3_600_000L || i.listings() < 3) return Reliability.UNRELIABLE;
        return i.searched() && ageMillis < 3_600_000L ? Reliability.VERIFIED : Reliability.ESTIMATED;
    }

    public record Listing(double unit, long count, double price) {}
    public record Server(boolean online, long players) {}

    /** Listings for one item, cheapest per unit first. */
    public static List<Listing> listings(String json) {
        List<Listing> out = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("listings")) {
            JsonObject o = e.getAsJsonObject();
            double unit = num(o, "unit_price"), price = num(o, "price");
            long count = (long) num(o, "count");
            if (unit > 0 && count > 0) out.add(new Listing(unit, count, price > 0 ? price : unit * count));
        }
        out.sort(Comparator.comparingDouble(Listing::unit));
        return out;
    }

    public static Optional<Server> server(String json) {
        JsonElement list = JsonParser.parseString(json).getAsJsonObject().get("donutsmp");
        if (list == null || !list.isJsonArray() || list.getAsJsonArray().isEmpty()) return Optional.empty();
        JsonObject o = list.getAsJsonArray().get(0).getAsJsonObject();
        return Optional.of(new Server(o.has("online") && o.get("online").getAsBoolean(), (long) num(o, "players_online")));
    }

    /** A crafting recipe whose slots may each accept several items (or #tags). */
    public record Raw(String output, int count, List<List<String>> slots) {}

    public static Optional<Raw> recipe(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        String type = o.get("type").getAsString().replace("minecraft:", "");
        List<List<String>> slots = new ArrayList<>();
        if (type.equals("crafting_shapeless")) {
            for (JsonElement e : o.getAsJsonArray("ingredients")) slots.add(options(e));
        } else if (type.equals("crafting_shaped")) {
            JsonObject key = o.getAsJsonObject("key");
            for (JsonElement row : o.getAsJsonArray("pattern"))
                for (char ch : row.getAsString().toCharArray())
                    if (ch != ' ') slots.add(options(key.get(String.valueOf(ch))));
        } else return Optional.empty();
        JsonObject result = o.getAsJsonObject("result");
        int count = result.has("count") ? result.get("count").getAsInt() : 1;
        return Optional.of(new Raw(Config.id(result.get("id").getAsString()), count, slots));
    }

    private static List<String> options(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e.isJsonArray()) e.getAsJsonArray().forEach(x -> out.add(Config.id(x.getAsString())));
        else out.add(Config.id(e.getAsString()));
        return out;
    }

    /** Picks the cheapest priced item for every slot. Recipes with an unpriced slot are dropped. */
    public static List<Recipe> resolve(List<Raw> raws, Map<String, List<String>> tags, Map<String, Price> market) {
        List<Recipe> known = new ArrayList<>();
        Map<String, Price> cost = new HashMap<>(market);
        for (int pass = 0; pass < 4; pass++) {
            known.clear();
            for (Raw r : raws) {
                Map<String, Integer> in = new HashMap<>();
                for (List<String> slot : r.slots()) {
                    String best = null;
                    for (String option : expand(slot, tags, 0)) {
                        Price p = cost.get(option);
                        if (p != null && (best == null || p.unit() < cost.get(best).unit())) best = option;
                    }
                    if (best == null) { in.clear(); break; }
                    in.merge(best, 1, Integer::sum);
                }
                if (!in.isEmpty()) known.add(new Recipe(r.output(), r.count(), in));
            }
            cost = Profit.unitCosts(market, known);
        }
        return known;
    }

    private static List<String> expand(List<String> options, Map<String, List<String>> tags, int depth) {
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (!o.startsWith("#")) out.add(o);
            else if (depth < 5) out.addAll(expand(tags.getOrDefault(o.substring(1), List.of()), tags, depth + 1));
        }
        return out;
    }
}
