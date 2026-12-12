package net.iqaddons.mod.integration.rpc;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.runs.RunsClient;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * The player's own IQ profile for the Rich Presence. Fetched async at most once a minute and only when
 * the presence asks, so a run end or session start refreshes it without any per-tick traffic.
 */
@Slf4j
public final class RpcProfileCache {

    public static final RpcProfileCache INSTANCE = new RpcProfileCache();

    private static final long MIN_INTERVAL_MS = 60_000L;

    private volatile @Nullable RpcProfile current;
    private volatile long lastRequestAt;
    private volatile boolean inFlight;

    private RpcProfileCache() {
    }

    public @Nullable RpcProfile current() {
        return current;
    }

    public void clear() {
        current = null;
        lastRequestAt = 0L;
    }

    /** Never two requests at once; otherwise at most one a minute, unless forced (a run just reached the server). */
    public static boolean shouldRequest(long now, long lastRequestAt, boolean inFlight, boolean force) {
        if (inFlight) return false;
        return force || now - lastRequestAt >= MIN_INTERVAL_MS;
    }

    /** Requests a fresh profile unless one is pending or was asked for less than a minute ago. */
    public void refresh(Runnable onUpdate) {
        refresh(onUpdate, false);
    }

    public synchronized void refresh(Runnable onUpdate, boolean force) {
        long now = System.currentTimeMillis();
        if (!shouldRequest(now, lastRequestAt, inFlight, force)) return;
        UUID id = Minecraft.getInstance().getUser().getProfileId();
        if (id == null) return;

        inFlight = true;
        lastRequestAt = now;
        RunsClient.INSTANCE.player(id.toString()).whenComplete((reply, error) -> {
            // A failed request keeps the last profile; only "not found" (no runs, no points) clears it.
            RpcProfile next = current;
            if (error == null && reply != null && reply.status() == 200 && reply.body() != null) {
                try {
                    next = RpcProfile.fromJson(reply.body());
                } catch (RuntimeException e) {
                    log.debug("Bad IQ profile for Rich Presence", e);
                }
            } else if (error == null && reply != null && reply.status() == 404) {
                next = null;
            } else {
                log.debug("IQ profile for Rich Presence unavailable: {}", error != null ? error.toString() : reply == null ? "no reply" : reply.status());
            }
            inFlight = false;
            if (!Objects.equals(next, current)) {
                current = next;
                Minecraft.getInstance().execute(onUpdate);
            }
        });
    }
}
