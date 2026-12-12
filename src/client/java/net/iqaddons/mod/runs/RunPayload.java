package net.iqaddons.mod.runs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.UUID;

/** JSON helpers matching the iq-runs submission schema (vps/iq-runs/src/payload.ts). */
final class RunPayload {
    /** Same rule as the server (vps/iq-runs/src/payload.ts MC_NAME). */
    private static final java.util.regex.Pattern MC_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,16}");
    static final int MAX_SERVER_NAME = 64;
    static final int MAX_LINE = 256;

    private RunPayload() {}

    /** Strips NUL and truncates to max chars. */
    static String clean(String s, int max) {
        String v = s == null ? "" : s.replace("\u0000", "");
        return v.length() > max ? v.substring(0, max) : v;
    }

    static long clampMs(long ms) {
        return Math.max(0L, ms);
    }

    /** Rank color of a name (0-9, a-f) or null; the game sets the live lookup (RankColors), tests may set their own. */
    static volatile java.util.function.Function<String, Character> rankLookup = name -> null;

    static JsonObject player(UUID uuid, String name) {
        JsonObject o = new JsonObject();
        if (uuid == null) o.add("uuid", com.google.gson.JsonNull.INSTANCE);
        else o.addProperty("uuid", uuid.toString().toLowerCase(java.util.Locale.ROOT));
        String sent = name(name);
        o.addProperty("name", sent);
        // Shared rank color: one character only (server schema), sent only for a resolved name.
        Character rank = sent.isEmpty() ? null : rankLookup.apply(sent);
        if (rank != null && RANK.matcher(String.valueOf(rank)).matches()) o.addProperty("rank", String.valueOf(rank));
        return o;
    }

    private static final java.util.regex.Pattern RANK = java.util.regex.Pattern.compile("[0-9a-f]");

    /**
     * The name as sent: a Minecraft name ([A-Za-z0-9_]{1,16}), or "" (unresolved) for anything else.
     * The server rejects the whole run (400 "name") for any other value.
     * Chat-derived names (supply and fresh messages) arrive formatted, like "§b[MVP§c+§b] Name": the color codes
     * and the rank prefix are removed, and the last word is kept when it is a Minecraft name.
     */
    static String name(String name) {
        if (name == null) return "";
        if (MC_NAME.matcher(name).matches()) return name;
        String plain = name.replaceAll("§.?", "").strip();
        int space = plain.lastIndexOf(' ');
        String last = space >= 0 ? plain.substring(space + 1) : plain;
        return MC_NAME.matcher(last).matches() ? last : "";
    }

    static JsonArray array() {
        return new JsonArray();
    }
}
