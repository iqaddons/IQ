package net.iqaddons.mod.integration.rpc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** The parts of the player's own IQ profile ({@code GET player}) the presence can show. */
public record RpcProfile(@Nullable Integer rank, int points, int wins, int top10, @Nullable Long bestMs, int completions) {

    public static @NotNull RpcProfile fromJson(@NotNull JsonObject body) {
        JsonObject stats = body.has("stats") && body.get("stats").isJsonObject() ? body.getAsJsonObject("stats") : null;
        Long best = number(body, "bestMs") == null ? null : number(body, "bestMs").longValue();
        Number rank = number(body, "rank");
        return new RpcProfile(
                rank == null ? null : rank.intValue(),
                intOr0(body, "points"),
                intOr0(body, "wins"),
                intOr0(body, "top10"),
                best,
                stats == null ? 0 : intOr0(stats, "totalRuns"));
    }

    private static int intOr0(JsonObject o, String key) {
        Number n = number(o, key);
        return n == null ? 0 : n.intValue();
    }

    private static @Nullable Number number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        return e.getAsNumber();
    }
}
