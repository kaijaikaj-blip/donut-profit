package dev.donutprofit;

import dev.donutprofit.core.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** Reads menus the player has opened. It never clicks, pages or sends anything. */
final class MenuWatcher {
    final MenuReader reader = new MenuReader();
    private long blockUsed;
    private Screen last;
    private boolean fromBlock, dumped;

    MenuWatcher() {
        // A chest renamed to look like the auction house is opened by clicking a block.
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            blockUsed = System.currentTimeMillis();
            return InteractionResult.PASS;
        });
    }

    void tick(Minecraft mc) {
        Screen screen = mc.gui.screen();
        if (!(screen instanceof AbstractContainerScreen<?> container)) { last = null; return; }
        long now = System.currentTimeMillis();
        if (screen != last) {
            last = screen;
            fromBlock = now - blockUsed < 1500;
            dumped = false;
        }
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        boolean auction = title.startsWith("auction"), order = title.contains("order");
        if (fromBlock || (!auction && !order)) return;

        int read = 0;
        StringBuilder dump = new StringBuilder(screen.getTitle().getString()).append('\n');
        for (Slot slot : container.getMenu().slots) {
            if (slot.container instanceof Inventory || slot.index >= 45) continue;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;
            String item = Config.id(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            if (item.endsWith("shulker_box")) continue; // price depends on the contents
            List<String> lines = stack.getTooltipLines(Item.TooltipContext.EMPTY, mc.player, TooltipFlag.NORMAL)
                    .stream().map(c -> c.getString()).toList();
            dump.append(item).append(' ').append(lines).append('\n');
            if (auction) {
                var price = MenuReader.auctionPrice(lines);
                if (price.isPresent()) { reader.sawAuction(item, price.getAsDouble() / stack.getCount(), now); read++; }
            } else {
                var found = MenuReader.order(item, lines);
                if (found.isPresent()) { reader.sawOrder(found.get(), now); read++; }
            }
        }
        // If nothing was understood, save the text so the parser can be corrected.
        if (read == 0 && !dumped && now - blockUsed > 1500) {
            dumped = true;
            try {
                Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("donutprofit")
                        .resolve(auction ? "auction-menu.txt" : "order-menu.txt"), dump);
            } catch (IOException ignored) { }
        }
    }
}
