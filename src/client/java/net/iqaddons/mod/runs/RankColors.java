package net.iqaddons.mod.runs;

import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Hypixel rank colors of player names, learned on this client only (chat names and the tab list) and kept in a
 * small local file, so run names (leaderboard, hover, WR announce) show in their rank color. Never sent anywhere.
 * Names never seen by this client use the caller's fallback color.
 */
@Slf4j
public final class RankColors {
    static final int MAX_ENTRIES = 2000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern COLOR = Pattern.compile("[0-9a-f]");

    private static final class Holder {
        static final RankColors LIVE = new RankColors(net.fabricmc.loader.api.FabricLoader.getInstance()
                .getConfigDir().resolve("iqaddons-rank-colors.txt"));
    }

    /** The game instance (file-backed). Only touch this from the game. */
    public static RankColors get() {
        return Holder.LIVE;
    }

    private final @Nullable Path file;
    private final Map<String, Character> colors = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Character> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private boolean loaded;

    /** file null: memory only (tests). */
    RankColors(@Nullable Path file) {
        this.file = file;
    }

    public static RankColors inMemory() {
        return new RankColors(null);
    }

    /**
     * Learns from a colored nick as {@code StringUtils.formatPlayerNick} returns it: color codes, then the name
     * ({@code "§b§lName"}). The last color code (0-9, a-f) before the name is the rank color. Anything else is ignored.
     */
    public void learn(@Nullable String coloredNick) {
        if (coloredNick == null) return;
        char color = 0;
        int i = 0;
        while (i + 1 < coloredNick.length() && coloredNick.charAt(i) == '§') {
            char c = Character.toLowerCase(coloredNick.charAt(i + 1));
            if (COLOR.matcher(String.valueOf(c)).matches()) color = c;
            i += 2;
        }
        String name = coloredNick.substring(i);
        if (color == 0 || !NAME.matcher(name).matches()) return;
        put(name, color);
    }

    /** The color code character (0-9, a-f) of a known name, else null. */
    public @Nullable Character code(@Nullable String name) {
        if (name == null) return null;
        synchronized (this) {
            loadOnce();
            return colors.get(name.toLowerCase(Locale.ROOT));
        }
    }

    /** "§x" for a known name, else fallback. */
    public @NotNull String color(@Nullable String name, @NotNull String fallback) {
        if (name == null) return fallback;
        Character c;
        synchronized (this) {
            loadOnce();
            c = colors.get(name.toLowerCase(Locale.ROOT));
        }
        return c == null ? fallback : "§" + c;
    }

    private void put(String name, char color) {
        List<String> snapshot = null;
        synchronized (this) {
            loadOnce();
            Character old = colors.put(name.toLowerCase(Locale.ROOT), color);
            if (old == null || old != color) snapshot = lines();
        }
        if (snapshot != null && file != null) save(snapshot);
    }

    private List<String> lines() {
        List<String> out = new ArrayList<>(colors.size());
        colors.forEach((n, c) -> out.add(n + "=" + c));
        return out;
    }

    private void loadOnce() {
        if (loaded) return;
        loaded = true;
        if (file == null || !Files.isRegularFile(file)) return;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq <= 0 || eq != line.length() - 2) continue;
                String name = line.substring(0, eq);
                char c = line.charAt(eq + 1);
                if (NAME.matcher(name).matches() && COLOR.matcher(String.valueOf(c)).matches()) {
                    colors.put(name.toLowerCase(Locale.ROOT), c);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Failed to read rank colors", e);
        }
    }

    /** Off the calling thread; the last write wins, and a lost write only costs a color until the name is seen again. */
    private void save(List<String> snapshot) {
        Path target = file;
        if (target == null) return;
        Thread.ofVirtual().start(() -> {
            synchronized (RankColors.class) {
                try {
                    Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
                    Files.write(tmp, snapshot, StandardCharsets.UTF_8);
                    Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException | RuntimeException e) {
                    log.warn("Failed to save rank colors", e);
                }
            }
        });
    }
}
