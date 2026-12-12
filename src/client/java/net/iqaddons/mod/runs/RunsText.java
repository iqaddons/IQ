package net.iqaddons.mod.runs;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Constants and the Mojang serverId formula shared with the iq-runs service (vps/iq-runs/src/auth.ts). */
public final class RunsText {
    private static final String PRODUCTION = "https://license.kuudra.net/api/v1/runs/";
    private static final String DEV_PREFIX = "http://127.0.0.1:";

    /** Service root; ends with a slash. Submitting is a POST to this URI itself. */
    public static final URI BASE = resolveBase(System.getProperty("iq.runs.base"));

    /** Pseudo status for "no HTTP response". */
    public static final int NETWORK_ERROR = -1;

    /** What to do with a submit attempt that ended with a given status. */
    public enum Verdict { ACCEPTED, REJECTED, RETRY }

    private RunsText() {}

    /** A 401 on the first pass clears the token and logs in again; a second 401 is final. */
    public static boolean shouldReauth(int status, int pass) {
        return status == 401 && pass == 0;
    }

    /** 2xx accepted; network error or 5xx retried; everything else (3xx, 4xx) is final. */
    public static Verdict verdict(int status) {
        if (status >= 200 && status < 300) return Verdict.ACCEPTED;
        if (status == NETWORK_ERROR || status >= 500) return Verdict.RETRY;
        return Verdict.REJECTED;
    }

    public static final String LINK_OK = "Discord account linked! Record roles will sync within a minute.";
    public static final String LINK_INVALID = "That code is invalid or expired. Use /link in the IQ Discord to get a new one.";
    public static final String LINK_RATE_LIMITED = "Too many link attempts. Try again later.";

    /** Upper-cased code from {@code /iq runs link <code>}, or null when it cannot be a link code (6 of A-Z, 0-9). */
    public static String normalizeLinkCode(String raw) {
        if (raw == null) return null;
        String code = raw.trim().toUpperCase(java.util.Locale.ROOT);
        return code.matches("[A-Z0-9]{6}") ? code : null;
    }

    /** Chat text for a link reply status, or null when the caller should show the generic failure. */
    public static String linkMessage(int status) {
        return switch (status) {
            case 200 -> LINK_OK;
            case 400, 404 -> LINK_INVALID;
            case 429 -> LINK_RATE_LIMITED;
            default -> null;
        };
    }

    private static final String BLOCKED_PREFIX = "§d§l[IQ] §r§cThis run won't count. ";

    /** "A", "A and B", "A, B and C". */
    public static String joinNames(java.util.List<String> names) {
        if (names.size() <= 1) return names.isEmpty() ? "" : names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    /** Chat line for a 403 ban answer ({@code banned} or {@code banned_member}), or null when it is not one. */
    public static String blockedMessage(int status, com.google.gson.JsonObject body) {
        if (status != 403 || body == null || !body.has("error") || !body.get("error").isJsonPrimitive()) return null;
        String error = body.get("error").getAsString();
        if ("banned".equals(error)) return BLOCKED_PREFIX + "You are blocked from the IQ leaderboard.";
        if (!"banned_member".equals(error) || !body.has("names") || !body.get("names").isJsonArray()) return null;
        java.util.List<String> names = new java.util.ArrayList<>();
        for (com.google.gson.JsonElement e : body.getAsJsonArray("names")) {
            if (e.isJsonPrimitive()) names.add(e.getAsString());
        }
        if (names.isEmpty()) return null;
        return BLOCKED_PREFIX + joinNames(names) + (names.size() == 1 ? " is" : " are")
                + " blocked from the IQ leaderboard.";
    }

    static URI resolveBase(String override) {
        if (override != null && override.startsWith(DEV_PREFIX)) {
            try {
                return URI.create(override.endsWith("/") ? override : override + "/");
            } catch (IllegalArgumentException ignored) {
                // fall through to production
            }
        }
        return URI.create(PRODUCTION);
    }

    /** SHA-1 hex of {@code "iq-runs:" + challenge}; must match the server byte for byte. */
    public static String mojangServerId(String challenge) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(("iq-runs:" + challenge).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
