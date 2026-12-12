package net.iqaddons.mod.runs;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * One chat line when the Daily, Weekly or Monthly leaderboard resets (00:00 UTC-4, the same cut as the
 * server; Lifetime never resets), as in "[IQ] New day, new records! Daily WR and rewards have been reset".
 * Worked out from the clock alone: no server call. Checked once a second while in a world; a reset
 * seen more than {@link #LATE_MS} late (game started after it, PC woke from sleep) is skipped.
 */
public final class PeriodReset {
    public static final PeriodReset INSTANCE = new PeriodReset();
    /** The server's period cut (Hypixel time). */
    static final ZoneOffset ZONE = ZoneOffset.ofHours(-4);
    static final long LATE_MS = 2 * 60_000L;

    private long lastCheckMs = -1;
    private int ticks;

    private PeriodReset() {}

    public void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 20 == 0) check(client, System.currentTimeMillis());
        });
    }

    private void check(Minecraft client, long nowMs) {
        long prev = lastCheckMs;
        lastCheckMs = nowMs;
        if (prev < 0 || client.player == null || !WrSettings.resetAlert()) return;
        String line = text(crossed(prev, nowMs));
        if (line != null) client.player.sendSystemMessage(Component.literal(line));
    }

    /** Categories whose period started in (prevMs, nowMs] no more than LATE_MS ago. */
    public static @NotNull Set<RecordAnnounce.Category> crossed(long prevMs, long nowMs) {
        Set<RecordAnnounce.Category> out = EnumSet.noneOf(RecordAnnounce.Category.class);
        if (nowMs <= prevMs) return out;
        for (RecordAnnounce.Category c : List.of(RecordAnnounce.Category.DAILY, RecordAnnounce.Category.WEEKLY, RecordAnnounce.Category.MONTHLY)) {
            long start = periodStart(c, nowMs);
            if (prevMs < start && start <= nowMs && nowMs - start <= LATE_MS) out.add(c);
        }
        return out;
    }

    /** Start of the current period of c at nowMs (00:00 UTC-4; weeks start on Monday). */
    static long periodStart(RecordAnnounce.Category c, long nowMs) {
        ZonedDateTime day = Instant.ofEpochMilli(nowMs).atZone(ZONE).toLocalDate().atStartOfDay(ZONE);
        ZonedDateTime start = switch (c) {
            case DAILY -> day;
            case WEEKLY -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTHLY -> day.withDayOfMonth(1);
            case LIFETIME -> Instant.EPOCH.atZone(ZONE);
        };
        return start.toInstant().toEpochMilli();
    }

    /** "§d§l[IQ] §r§bNew week, new records! §7Daily and Weekly WRs and rewards have been reset", or null when nothing reset. */
    public static @Nullable String text(@NotNull Set<RecordAnnounce.Category> reset) {
        if (reset.isEmpty()) return null;
        String greeting = reset.contains(RecordAnnounce.Category.MONTHLY) ? "New month"
                : reset.contains(RecordAnnounce.Category.WEEKLY) ? "New week" : "New day";
        List<String> labels = new ArrayList<>();
        for (RecordAnnounce.Category c : reset) labels.add(c.label);
        String names = labels.size() == 1 ? labels.get(0)
                : String.join(", ", labels.subList(0, labels.size() - 1)) + " and " + labels.getLast();
        return "§d§l[IQ] §r§b" + greeting + ", new records! §7" + names + (labels.size() == 1 ? " WR" : " WRs")
                + " and rewards have been reset";
    }
}
