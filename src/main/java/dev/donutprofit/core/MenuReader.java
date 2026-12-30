package dev.donutprofit.core;

import dev.donutprofit.core.Profit.*;
import java.util.*;
import java.util.regex.*;

/** Understands the price text of /ah and /order items and remembers what was seen. */
public final class MenuReader {
    private static final String NUM = "([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kmbt]?)";
    private static final Pattern MONEY = Pattern.compile("\\$\\s*" + NUM, Pattern.CASE_INSENSITIVE);
    private static final Pattern PROGRESS = Pattern.compile(NUM + "\\s*/\\s*" + NUM + "\\s*delivered", Pattern.CASE_INSENSITIVE);
    private static final long KEEP = 10 * 60_000L;

    private static double amount(String digits, String suffix) {
        double v = Double.parseDouble(digits.replace(",", ""));
        return v * switch (suffix.toLowerCase(Locale.ROOT)) { case "k" -> 1e3; case "m" -> 1e6; case "b" -> 1e9; case "t" -> 1e12; default -> 1; };
    }

    private static String clean(String line) { return line.replaceAll("§.", "").trim(); }

    /** Price of the whole stack from an auction tooltip. */
    public static OptionalDouble auctionPrice(List<String> lines) {
        for (String raw : lines) {
            String line = clean(raw);
            Matcher m = MONEY.matcher(line);
            if (line.toLowerCase(Locale.ROOT).startsWith("price:") && m.find())
                return OptionalDouble.of(amount(m.group(1), m.group(2)));
        }
        return OptionalDouble.empty();
    }

    /** Price per item and remaining quantity from an order tooltip. */
    public static Optional<Market.Order> order(String item, List<String> lines) {
        double each = 0, open = 0;
        for (String raw : lines) {
            String line = clean(raw);
            Matcher money = MONEY.matcher(line), progress = PROGRESS.matcher(line);
            if (line.toLowerCase(Locale.ROOT).contains("each") && money.find()) each = amount(money.group(1), money.group(2));
            if (progress.find()) open = amount(progress.group(3), progress.group(4)) - amount(progress.group(1), progress.group(2));
        }
        return each > 0 && open >= 1 ? Optional.of(new Market.Order(item, each, (long) open)) : Optional.empty();
    }

    private record Seen(double unit, long at) {}
    private record SeenOrder(Market.Order order, long at) {}
    private final Map<String, Seen> auctions = new HashMap<>();
    private final Map<String, SeenOrder> orders = new HashMap<>();

    public void sawAuction(String item, double unit, long now) {
        Seen old = auctions.get(item);
        if (old == null || unit <= old.unit() || now - old.at() > 60_000) auctions.put(item, new Seen(unit, now));
    }

    public void sawOrder(Market.Order o, long now) {
        SeenOrder old = orders.get(o.item());
        if (old == null || o.each() >= old.order().each() || now - old.at() > 60_000) orders.put(o.item(), new SeenOrder(o, now));
    }

    /** Sighted prices to use instead of the download: cheaper ones, or any when the download is old. */
    public Map<String, Price> livePrices(Market.Snapshot snap, long now) {
        Map<String, Price> out = new HashMap<>();
        auctions.forEach((item, s) -> {
            Market.Item api = snap.items().get(item);
            if (now - s.at() > KEEP || (api != null && now - snap.at() < 30 * 60_000L && api.lowest() < s.unit())) return;
            out.put(item, new Price(s.unit(), now - s.at() < 5 * 60_000 ? Reliability.VERIFIED : Reliability.ESTIMATED));
        });
        return out;
    }

    /** Downloaded orders plus sighted ones, best first. */
    public List<Market.Order> mergeOrders(List<Market.Order> api, long apiAt, long now) {
        List<Market.Order> out = new ArrayList<>(api);
        orders.forEach((item, s) -> {
            if (now - s.at() > KEEP) return;
            if (now - apiAt > 30 * 60_000L) out.removeIf(o -> o.item().equals(item));
            out.add(s.order());
        });
        out.sort(Comparator.comparingDouble(Market.Order::each).reversed());
        return out;
    }
}
