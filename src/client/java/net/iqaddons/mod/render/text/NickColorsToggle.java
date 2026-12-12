package net.iqaddons.mod.render.text;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The /iq nicks toggle switch: animated custom nick colors on or off (on by default). Kept in
 * config/iq/nick-colors.txt ("off" when turned off) so it survives restarts; any read or write
 * failure keeps the colors on.
 */
public final class NickColorsToggle {
    private static volatile Boolean enabled;

    private NickColorsToggle() {}

    public static boolean enabled() {
        Boolean value = enabled;
        if (value == null) enabled = value = load();
        return value;
    }

    /** Sets and saves the switch; returns false when it could not be saved (it still applies until restart). */
    public static boolean set(boolean on) {
        enabled = on;
        try {
            Path file = file();
            if (on) {
                Files.deleteIfExists(file);
            } else {
                Files.createDirectories(file.getParent());
                Files.writeString(file, "off");
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean load() {
        try {
            Path file = file();
            return !Files.exists(file) || !Files.readString(file).trim().equalsIgnoreCase("off");
        } catch (Throwable e) {
            return true; // no Fabric loader (plain JVM tests) or unreadable file
        }
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("iq").resolve("nick-colors.txt");
    }
}
