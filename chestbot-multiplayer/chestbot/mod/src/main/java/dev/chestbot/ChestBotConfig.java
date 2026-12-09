package dev.chestbot;

import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Настройки мода, лежат в config/chestbot.properties. */
public final class ChestBotConfig {
    public static int cooldownSeconds = 600;   // КД сундука
    public static boolean fastLoot = true;     // быстрый лут: несколько слотов за тик
    public static int maxChests = 0;           // сколько сундуков залутать за запуск, 0 = без лимита

    private ChestBotConfig() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("chestbot.properties");
    }

    public static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) { save(); return; }
            Properties pr = new Properties();
            try (InputStream in = Files.newInputStream(f)) { pr.load(in); }
            cooldownSeconds = Math.max(10, Integer.parseInt(pr.getProperty("cooldown_seconds", "600").trim()));
            fastLoot = Boolean.parseBoolean(pr.getProperty("fast_loot", "true").trim());
            maxChests = Math.max(0, Integer.parseInt(pr.getProperty("max_chests", "0").trim()));
        } catch (Exception ignored) {
            // оставляем значения по умолчанию
        }
    }

    public static void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("cooldown_seconds", Integer.toString(cooldownSeconds));
            pr.setProperty("fast_loot", Boolean.toString(fastLoot));
            pr.setProperty("max_chests", Integer.toString(maxChests));
            try (OutputStream out = Files.newOutputStream(file())) {
                pr.store(out, "ChestBot: cooldown_seconds, fast_loot (true/false), max_chests (0 = no limit)");
            }
        } catch (Exception ignored) {
        }
    }
}
