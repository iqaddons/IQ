package net.iqaddons.mod.render.text;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Which nicks get a custom color, shared by every renderer.
 *
 * The table is immutable and swapped atomically when a new list arrives from the server,
 * so render threads read it without locks. Lookups never allocate: a nick is a whole word
 * of [A-Za-z0-9_], hashed with String.hashCode over its lowercase form while scanning.
 */
public final class NickStyles {
    public static final int MAX_NICK_LENGTH = 16;
    public static final int MAX_NICKS = 5_000;
    private static final int MAX_PALETTE = 8;
    private static final long DEFAULT_CYCLE_MILLIS = 6_000L;
    private static final Pattern NICK = Pattern.compile("[A-Za-z0-9_]{1," + MAX_NICK_LENGTH + "}");
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    /**
     * Colors of a nick; a single color is a one-entry palette, which the wave keeps constant.
     * {@code icon} (a record icon such as "⚡", or null) is drawn right before the name in
     * {@code iconColor} (RGB, or -1 to keep the surrounding color). {@code hover} (or null) is the
     * tooltip of the icon, such as "Current Daily WR holder (IQ)"; it is built here from the
     * category, never taken as text from the server.
     */
    public record NickStyle(int[] palette, long cycleMillis, String icon, int iconColor, String hover, String glyph) {
        public NickStyle(int[] palette, long cycleMillis) { this(palette, cycleMillis, null, -1, null, null); }
        public NickStyle(int[] palette, long cycleMillis, String icon, int iconColor) { this(palette, cycleMillis, icon, iconColor, null, null); }

        /** What is drawn before the name: the category's picture glyph (font iq:default) if known, else the text icon. */
        public String mark() { return glyph != null ? glyph : icon; }
    }

    /**
     * Picture glyphs in the iq:default font (assets/iq/font/default.json, textures chat/*.png): 16x16 pixel art
     * drawn 8 px tall (2 texels per GUI px: crisp at GUI scale 2 and 4). Each mark is three characters: the
     * white/grey base, tinted with the icon color from the server, then a -9 px space and the translucent white
     * shine drawn over it, so any configured color keeps the highlight.
     */
    private static final String SHINE_BACK = "\uE0F0";
    private static final Map<String, String> CATEGORY_GLYPHS = Map.of(
            "daily", "\uE010" + SHINE_BACK + "\uE014", "weekly", "\uE011" + SHINE_BACK + "\uE014",
            "monthly", "\uE012" + SHINE_BACK + "\uE014", "lifetime", "\uE013" + SHINE_BACK + "\uE014");
    /** Badges from the runs styles file (VPS), by id; a badge without a picture uses its text icon. */
    private static final Map<String, String> BADGE_GLYPHS = Map.of(
            "bughunter", "\uE020" + SHINE_BACK + "\uE021");
    /** A badge label from the server: plain words only, so it can never carry formatting or long text. */
    private static final java.util.regex.Pattern BADGE_LABEL = java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9 '!.-]{0,23}");

    /** Default icon color of each record category (the Discord WR role colors); the server's "iconColor" wins. */
    private static final Map<String, Integer> CATEGORY_ICON_COLORS = Map.of(
            "daily", 0x2ECC71, "weekly", 0xA54CAE, "monthly", 0x003AFF, "lifetime", 0x3C00FF);
    private static final Map<String, String> CATEGORY_LABELS = Map.of(
            "daily", "Daily", "weekly", "Weekly", "monthly", "Monthly", "lifetime", "Lifetime");
    private static final int MAX_ICON_CODE_POINTS = 2;

    private static final Table DEFAULTS;
    static {
        NickStyle author = new NickStyle(new int[]{0x302040, 0x543070, 0x8854B8}, DEFAULT_CYCLE_MILLIS);
        Map<String, NickStyle> defaults = new LinkedHashMap<>();
        defaults.put("darkjota", author);
        defaults.put("darkerjota", author);
        DEFAULTS = Table.of(defaults);
    }

    private static volatile Table current = DEFAULTS;

    private NickStyles() {}

    public static Table current() { return current; }
    public static Table defaults() { return DEFAULTS; }
    public static void install(Table table) { current = table; }

    /** True for characters that can be part of a nick word; anything else ends it. */
    public static boolean isWordChar(int codePoint) {
        return codePoint == '_' || Character.isLetterOrDigit(codePoint);
    }

    /** ASCII-lowercases a nick character, or returns -1 if no nick can contain it. */
    public static int nickChar(int codePoint) {
        if (codePoint >= 'A' && codePoint <= 'Z') return codePoint + ('a' - 'A');
        if (codePoint >= 'a' && codePoint <= 'z' || codePoint >= '0' && codePoint <= '9' || codePoint == '_') return codePoint;
        return -1;
    }

    /**
     * Parses the server's {"nicks": {"Name": {"color": "#RRGGBB"} | {"palette": [...], "cycle": ms}}}.
     * Both shapes may also carry {"icon": "⚡", "category": "daily"} (the runs rewards list); an
     * invalid icon is dropped without dropping the colors.
     * Invalid entries are skipped; a document without a "nicks" object is rejected.
     */
    public static Table parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject() || !root.getAsJsonObject().has("nicks") || !root.getAsJsonObject().get("nicks").isJsonObject()) {
            throw new IllegalArgumentException("missing \"nicks\" object");
        }
        Map<String, NickStyle> styles = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().getAsJsonObject("nicks").entrySet()) {
            if (styles.size() >= MAX_NICKS) break;
            if (!NICK.matcher(entry.getKey()).matches() || !entry.getValue().isJsonObject()) continue;
            NickStyle style = parseStyle(entry.getValue().getAsJsonObject());
            if (style != null) styles.put(entry.getKey().toLowerCase(java.util.Locale.ROOT), style);
        }
        return Table.of(styles);
    }

    private static NickStyle parseStyle(JsonObject object) {
        try {
            String icon = icon(object.get("icon"));
            int iconColor = icon == null ? -1 : iconColor(object);
            String hover = icon == null ? null : hover(object);
            String glyph = icon == null ? null : glyph(object);
            if (object.has("color")) {
                Integer color = hex(object.get("color"));
                return color == null ? null : new NickStyle(new int[]{color}, DEFAULT_CYCLE_MILLIS, icon, iconColor, hover, glyph);
            }
            if (!object.has("palette") || !object.get("palette").isJsonArray()) return null;
            var array = object.getAsJsonArray("palette");
            if (array.size() < 1 || array.size() > MAX_PALETTE) return null;
            int[] palette = new int[array.size()];
            for (int i = 0; i < palette.length; i++) {
                Integer color = hex(array.get(i));
                if (color == null) return null;
                palette[i] = color;
            }
            long cycle = object.has("cycle") ? object.get("cycle").getAsLong() : DEFAULT_CYCLE_MILLIS;
            if (cycle < 500 || cycle > 60_000) return null;
            return new NickStyle(palette, cycle, icon, iconColor, hover, glyph);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** The picture glyph of a known record category or badge, else null (the text icon is drawn instead). */
    private static String glyph(JsonObject object) {
        String category = key(object, "category");
        if (category != null) return CATEGORY_GLYPHS.get(category);
        String badge = key(object, "badge");
        return badge == null ? null : BADGE_GLYPHS.get(badge);
    }

    private static String key(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive()) return null;
        return value.getAsString().toLowerCase(java.util.Locale.ROOT);
    }

    /** "Current Daily WR holder (IQ)" for a known record category, "Bug Hunter (IQ)" for a badge, else null. */
    private static String hover(JsonObject object) {
        String category = key(object, "category");
        if (category != null) {
            String label = CATEGORY_LABELS.get(category);
            return label == null ? null : "Current " + label + " WR holder (IQ)";
        }
        if (key(object, "badge") == null) return null;
        JsonElement label = object.get("label");
        if (label == null || !label.isJsonPrimitive()) return null;
        String text = label.getAsString();
        return BADGE_LABEL.matcher(text).matches() ? text + " (IQ)" : null;
    }

    /** A short printable icon (1-2 code points, no formatting codes or whitespace), else null. */
    private static String icon(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String text = element.getAsString();
        int count = text.codePointCount(0, text.length());
        if (count < 1 || count > MAX_ICON_CODE_POINTS) return null;
        boolean printable = text.codePoints().allMatch(cp -> cp != '§' && !Character.isWhitespace(cp)
                && !Character.isISOControl(cp) && Character.isDefined(cp) && !isWordChar(cp));
        return printable ? text : null;
    }

    private static int iconColor(JsonObject object) {
        Integer explicit = object.has("iconColor") ? hex(object.get("iconColor")) : null;
        if (explicit != null) return explicit;
        String category = key(object, "category");
        Integer color = category == null ? null : CATEGORY_ICON_COLORS.get(category);
        return color == null ? -1 : color;
    }

    /**
     * The manual nick list overlaid with the runs rewards: for the same name the reward wins,
     * every other entry of both lists is kept. The result is capped at {@link #MAX_NICKS}.
     */
    public static Table merge(Table nicks, Table rewards) {
        if (rewards == null || rewards.size() == 0) return nicks;
        Map<String, NickStyle> merged = new LinkedHashMap<>();
        rewards.forEach(merged::put);
        nicks.forEach((key, style) -> {
            if (merged.size() < MAX_NICKS) merged.putIfAbsent(key, style);
        });
        return Table.of(merged);
    }

    private static Integer hex(JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String text = element.getAsString();
        return HEX.matcher(text).matches() ? Integer.parseInt(text.substring(1), 16) : null;
    }

    /** Open-addressing table keyed by the lowercase nick. */
    public static final class Table {
        private final String[] keys;
        private final int[] hashes;
        private final NickStyle[] styles;
        private final int mask;
        private final int size;
        private int icons;

        private Table(int capacity, int size) {
            this.keys = new String[capacity];
            this.hashes = new int[capacity];
            this.styles = new NickStyle[capacity];
            this.mask = capacity - 1;
            this.size = size;
        }

        static Table of(Map<String, NickStyle> lowercaseStyles) {
            int capacity = 8;
            while (capacity < lowercaseStyles.size() * 2) capacity <<= 1;
            Table table = new Table(capacity, lowercaseStyles.size());
            lowercaseStyles.forEach((key, style) -> {
                int hash = key.hashCode();
                int slot = spread(hash) & table.mask;
                while (table.keys[slot] != null) slot = (slot + 1) & table.mask;
                table.keys[slot] = key; table.hashes[slot] = hash; table.styles[slot] = style;
                if (style.icon() != null) table.icons++;
            });
            return table;
        }

        public int size() { return size; }

        /** True when at least one nick carries a record icon. */
        public boolean hasIcons() { return icons > 0; }

        /** Visits every entry (lowercase nick, style) in slot order. */
        public void forEach(java.util.function.BiConsumer<String, NickStyle> action) {
            for (int slot = 0; slot < keys.length; slot++) if (keys[slot] != null) action.accept(keys[slot], styles[slot]);
        }

        /** Case-insensitive lookup by whole name; null when the name is not in the table. */
        public NickStyle get(String name) {
            if (name == null || name.isEmpty() || name.length() > MAX_NICK_LENGTH) return null;
            int[] codePoints = name.codePoints().toArray();
            int hash = 0;
            for (int cp : codePoints) {
                int c = nickChar(cp);
                if (c < 0) return null;
                hash = 31 * hash + c;
            }
            return find(codePoints, 0, codePoints.length, hash);
        }

        /** Cheap check by hash and length only; a false positive is resolved later by {@link #find}. */
        public boolean mightContain(int hash, int length) {
            for (int slot = spread(hash) & mask; keys[slot] != null; slot = (slot + 1) & mask) {
                if (hashes[slot] == hash && keys[slot].length() == length) return true;
            }
            return false;
        }

        /** Exact case-insensitive lookup of codePoints[start, start + length), already hashed in lowercase. */
        public NickStyle find(int[] codePoints, int start, int length, int hash) {
            for (int slot = spread(hash) & mask; keys[slot] != null; slot = (slot + 1) & mask) {
                if (hashes[slot] != hash || keys[slot].length() != length) continue;
                String key = keys[slot];
                boolean equal = true;
                for (int i = 0; i < length && equal; i++) equal = key.charAt(i) == nickChar(codePoints[start + i]);
                if (equal) return styles[slot];
            }
            return null;
        }

        private static int spread(int hash) { return hash ^ (hash >>> 16); }
    }
}
