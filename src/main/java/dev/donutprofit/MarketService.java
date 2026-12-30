package dev.donutprofit;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import dev.donutprofit.core.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Downloads (GET only), caches to disk and remembers price history. */
final class MarketService {
    private static final String BASE = "https://api.donutapi.app/v1";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path dir;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Guards.RequestBudget budget;

    Config config = new Config();
    Market.Snapshot snapshot = new Market.Snapshot(0, Map.of());
    List<Market.Order> orders = List.of();
    Map<String, List<Double>> history = new HashMap<>();
    volatile String status = "no data yet";
    volatile Market.Server server;
    final Map<String, List<Market.Listing>> books = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> bookTimes = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile long nextAllowed, lastSuccess, statusAt;
    volatile long checkedAt;
    private volatile boolean busy;

    MarketService(Path dir) {
        this.dir = dir;
        try {
            Files.createDirectories(dir);
            Config c = read("config.json", Config.class);
            if (c != null) config = c;
            Map<String, List<Double>> h = read("history.json", new TypeToken<Map<String, List<Double>>>() {}.getType());
            if (h != null) history = h;
            if (Files.exists(dir.resolve("items.json"))) snapshot = Market.items(Files.readString(dir.resolve("items.json")));
            if (Files.exists(dir.resolve("orders.json"))) orders = Market.orders(Files.readString(dir.resolve("orders.json")));
            if (snapshot.at() > 0) status = "cached data";
        } catch (IOException | RuntimeException e) {
            status = "could not read saved data: " + e.getMessage();
        }
        List<Instant> sent = new ArrayList<>();
        try {
            Long[] saved = read("requests.json", Long[].class);
            if (saved != null) for (Long t : saved) sent.add(Instant.ofEpochMilli(t));
        } catch (IOException | RuntimeException ignored) { }
        budget = new Guards.RequestBudget(4, 2700, sent);
    }

    private <T> T read(String name, java.lang.reflect.Type type) throws IOException {
        Path p = dir.resolve(name);
        return Files.exists(p) ? GSON.fromJson(Files.readString(p), type) : null;
    }

    private void write(String name, String text) throws IOException {
        Files.writeString(dir.resolve(name), text);
    }

    void save() {
        try { write("config.json", GSON.toJson(config)); }
        catch (IOException e) { status = "could not save settings"; }
    }

    int requestsLeft() {
        Instant monthAgo = Instant.now().minus(Duration.ofDays(30));
        return (int) Math.max(0, 2700 - budget.history().stream().filter(t -> t.isAfter(monthAgo)).count());
    }

    /** Every 60s while the menu is open (live), else at the background interval. onData runs on the download thread. */
    void refreshIfDue(boolean live, Runnable onData) {
        long now = System.currentTimeMillis();
        long every = live ? 60_000L : Math.max(20, config.refreshMinutes) * 60_000L;
        if (busy || now < nextAllowed || now - lastSuccess < every) return;
        // After a restart the cache may still be fresh.
        if (lastSuccess == 0 && now - snapshot.at() < every) return;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                String items = get("/ah/items");
                String open = get("/orders?limit=500");
                Market.Snapshot s = Market.items(items); // parse before overwriting the cache
                List<Market.Order> o = Market.orders(open);
                write("items.json", items);
                write("orders.json", open);
                apply(s, o);
                // Drop stack data once it is too old to match current prices.
                bookTimes.entrySet().removeIf(e -> {
                    boolean old = System.currentTimeMillis() - e.getValue() > 20 * 60_000L;
                    if (old) books.remove(e.getKey());
                    return old;
                });
                if (System.currentTimeMillis() - statusAt > 30 * 60_000L) {
                    statusAt = System.currentTimeMillis();
                    try { Market.server(get("/status")).ifPresent(v -> server = v); }
                    catch (IOException | RuntimeException ignored) { } // prices matter more than status
                }
                checkedAt = System.currentTimeMillis();
                lastSuccess = System.currentTimeMillis();
                status = "updated";
                onData.run();
            } catch (IOException | RuntimeException e) {
                status = "update failed: " + e.getMessage();
                nextAllowed = Math.max(nextAllowed, System.currentTimeMillis() + 2 * 60_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                busy = false;
            }
        }, "donutprofit-download");
        t.setDaemon(true);
        t.start();
    }

    /** Downloads the individual listings of one item. Cached for 20 minutes. */
    void checkStacks(String item, Runnable onData) {
        if (System.currentTimeMillis() < nextAllowed) { status = "waiting before the next request"; return; }
        if (System.currentTimeMillis() - bookTimes.getOrDefault(item, 0L) < 20 * 60_000L) { onData.run(); return; }
        Thread t = new Thread(() -> {
            try {
                String url = "/ah?item=" + java.net.URLEncoder.encode(item, java.nio.charset.StandardCharsets.UTF_8) + "&limit=45";
                books.put(item, Market.listings(get(url)));
                bookTimes.put(item, System.currentTimeMillis());
                status = "stacks loaded for " + item;
                onData.run();
            } catch (IOException | RuntimeException e) {
                status = "stack check failed: " + e.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "donutprofit-stacks");
        t.setDaemon(true);
        t.start();
    }

    private synchronized void apply(Market.Snapshot s, List<Market.Order> o) throws IOException {
        if (s.at() != snapshot.at()) {
            // Build a new map so the screen never reads a list while it changes.
            Map<String, List<Double>> next = new HashMap<>(history);
            s.items().forEach((k, v) -> {
                List<Double> h = new ArrayList<>(next.getOrDefault(k, List.of()));
                h.add(v.lowest());
                if (h.size() > 96) h.remove(0);
                next.put(k, h);
            });
            history = next;
        }
        snapshot = s;
        orders = o;
        write("history.json", new Gson().toJson(history));
    }

    private synchronized String get(String path) throws IOException, InterruptedException {
        if (!budget.tryAcquire(Instant.now())) throw new IOException("local request limit reached");
        write("requests.json", GSON.toJson(budget.history().stream().map(Instant::toEpochMilli).toList()));
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(20))
                .header("accept", "application/json").header("user-agent", "DonutProfit/0.2").GET().build();
        HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 429) {
            long wait = r.headers().firstValueAsLong("retry-after").orElse(600);
            nextAllowed = System.currentTimeMillis() + wait * 1000;
        }
        if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode());
        return r.body();
    }
}
