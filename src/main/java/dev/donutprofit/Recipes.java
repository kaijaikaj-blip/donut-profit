package dev.donutprofit;

import com.google.gson.*;
import dev.donutprofit.core.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/** Reads the recipes and item tags shipped inside the Minecraft jar. */
final class Recipes {
    final List<Market.Raw> raws = new ArrayList<>();
    final Map<String, List<String>> tags = new HashMap<>();

    Recipes() {
        ModContainer mc = FabricLoader.getInstance().getModContainer("minecraft").orElseThrow();
        mc.findPath("data/minecraft/recipe").ifPresent(root -> walk(root, (name, text) ->
                Market.recipe(text).ifPresent(raws::add)));
        mc.findPath("data/minecraft/tags/item").ifPresent(root -> walk(root, (name, text) -> {
            List<String> values = new ArrayList<>();
            for (JsonElement e : JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("values"))
                values.add(Config.id(e.isJsonObject() ? e.getAsJsonObject().get("id").getAsString() : e.getAsString()));
            tags.put(name, values);
        }));
    }

    private interface Reader { void read(String name, String text); }

    private static void walk(Path root, Reader reader) {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".json")).toList()) {
                String name = root.relativize(p).toString().replace('\\', '/').replace(".json", "");
                try { reader.read(name, Files.readString(p)); }
                catch (IOException | RuntimeException ignored) { } // skip a single odd file
            }
        } catch (IOException e) {
            System.err.println("[donutprofit] could not list recipes: " + e);
        }
    }
}
