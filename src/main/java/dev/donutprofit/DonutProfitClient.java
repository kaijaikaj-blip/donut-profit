package dev.donutprofit;

import com.mojang.blaze3d.platform.InputConstants;
import dev.donutprofit.core.*;
import dev.donutprofit.core.Analyzer.Page;
import dev.donutprofit.core.Analyzer.Row;
import java.time.*;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.sdl.SDLScancode;

public class DonutProfitClient implements ClientModInitializer {
    static MarketService market;
    static Map<Page, List<Row>> pages = new EnumMap<>(Page.class);
    private static Recipes recipes;
    private static MenuWatcher menus;
    private static Guards.Cooldown cooldown;
    private static Map<String, Row> alerted = null;
    private static Map<String, Double> lastPrices = new HashMap<>();
    private int ticks;

    @Override
    public void onInitializeClient() {
        market = new MarketService(FabricLoader.getInstance().getConfigDir().resolve("donutprofit"));
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("donutprofit", "main"));
        KeyMapping open = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.donutprofit.open",
                InputConstants.Type.KEYBOARD, SDLScancode.SDL_SCANCODE_RCTRL, category));
        menus = new MenuWatcher();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (ticks % 10 == 0 && onDonut(mc)) menus.tick(mc);
            while (open.consumeClick()) {
                if (mc.gui.screen() == null) {
                    recompute();
                    mc.setScreenAndShow(new ProfitScreen());
                }
            }
            boolean open60 = mc.gui.screen() instanceof ProfitScreen;
            // Once a second: download if due. Opening the menu downloads at once when data is over 60s old.
            if (++ticks % 20 == 0 && (open60 || onDonut(mc)))
                market.refreshIfDue(open60, () -> mc.execute(() -> {
                    recompute();
                    alerts(mc);
                    // In the background only, also load stack sizes for the best bulk deal.
                    if (!(mc.gui.screen() instanceof ProfitScreen))
                        pages.getOrDefault(Page.BULK, List.of()).stream().findFirst()
                                .ifPresent(r -> market.checkStacks(r.key(), () -> mc.execute(DonutProfitClient::recompute)));
                }));
            // Recalculate every 60s as well, so /ah and /order sightings stay current.
            if (ticks % 1200 == 0 && open60) recompute();
        });
    }

    private static boolean onDonut(Minecraft mc) {
        ServerData s = mc.getCurrentServer();
        if (s == null) return false;
        String host = s.ip.toLowerCase(Locale.ROOT).split(":")[0];
        return host.equals("donutsmp.net") || host.endsWith(".donutsmp.net");
    }

    static void recompute() {
        if (recipes == null) recipes = new Recipes();
        synchronized (market) {
            long now = System.currentTimeMillis();
            pages = Analyzer.run(market.config, market.snapshot,
                    menus.reader.mergeOrders(market.orders, market.snapshot.at(), now), recipes.raws, recipes.tags,
                    market.history, now, market.books, menus.reader.livePrices(market.snapshot, now));
        }
    }

    private static void alerts(Minecraft mc) {
        Config c = market.config;
        Map<String, Row> current = new HashMap<>();
        for (Page p : List.of(Page.AUCTION, Page.CRAFTING, Page.BULK, Page.BONES, Page.FARMS, Page.MINING, Page.SPAWNERS))
            for (Row r : pages.getOrDefault(p, List.of()))
                if (r.total() >= c.notifyProfit && r.label() != Profit.Reliability.UNRELIABLE)
                    current.put(p + ":" + r.key(), r);
        List<String> messages = new ArrayList<>();
        if (alerted != null) {
            current.forEach((k, r) -> {
                Row before = alerted.get(k);
                if (before == null) messages.add("New " + k + " (" + ProfitScreen.money(r.total()) + ", " + r.label() + ")");
                else if (k.startsWith("FARMS") && r.total() > before.total() * (1 + c.priceChangePercent / 100))
                    messages.add("Farm more profitable: " + r.name());
            });
            for (String k : alerted.keySet()) if (!current.containsKey(k)) messages.add("No longer above threshold: " + k);
        }
        market.snapshot.items().forEach((item, v) -> {
            Double old = lastPrices.put(item, v.lowest());
            if (old != null && v.listings() > 3 && v.lowest() * v.count() >= c.notifyProfit
                    && Math.abs(v.lowest() - old) / old * 100 >= c.priceChangePercent)
                messages.add("Price change: " + item + " " + ProfitScreen.money(old) + " -> " + ProfitScreen.money(v.lowest()));
        });
        alerted = current;
        if (!c.notifications || mc.player == null) return;
        if (cooldown == null) cooldown = new Guards.Cooldown(Duration.ofMinutes(c.cooldownMinutes));
        int shown = 0;
        for (String m : messages)
            if (shown < 3 && cooldown.allow(m.replaceAll("\\(.*", ""), Instant.now())) {
                mc.player.sendSystemMessage(Component.literal("[Donut Profit] " + m)); // local only, never sent
                shown++;
            }
    }
}
