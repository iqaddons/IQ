package net.iqaddons.mod.runs;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.iqaddons.mod.events.EventBus;
import net.iqaddons.mod.events.impl.ChatReceivedEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Profile on Party Join": when someone joins your party, shows their IQ profile (same as /iq profile)
 * with a [Kick] button under it. A player IQ has no runs from gets a short notice instead.
 * The lookup starts {@link #DELAY_TICKS} after the join line, never on the same tick.
 */
public final class PartyJoinProfile {
    public static final PartyJoinProfile INSTANCE = new PartyJoinProfile();
    static final int DELAY_TICKS = 10;
    private static final Pattern JOINED = Pattern.compile("^(?:\\[[^\\]]+\\] )?([A-Za-z0-9_]{2,16}) joined the party\\.?$");

    private record Pending(String name, int dueTick) {}

    private final Deque<Pending> pending = new ArrayDeque<>();
    private int tick;

    private PartyJoinProfile() {}

    public void register() {
        EventBus.subscribe(ChatReceivedEvent.class, this::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            tick++;
            while (!pending.isEmpty() && pending.peekFirst().dueTick() <= tick) lookup(client, pending.pollFirst().name());
        });
    }

    private void onChat(@NotNull ChatReceivedEvent event) {
        if (!WrSettings.profileOnPartyJoin()) return;
        String name = joinedName(event.getStrippedMessage());
        if (name == null) return;
        // Chat can arrive off the render thread; the queue is only touched there.
        Minecraft.getInstance().execute(() -> pending.addLast(new Pending(name, tick + DELAY_TICKS)));
    }

    /** The player name of a "[VIP+] Name joined the party." line, or null. */
    public static @Nullable String joinedName(@NotNull String stripped) {
        Matcher m = JOINED.matcher(stripped.trim());
        return m.matches() ? m.group(1) : null;
    }

    private void lookup(@NotNull Minecraft client, @NotNull String name) {
        if (client.player == null || !WrSettings.profileOnPartyJoin()) return;
        RunsClient.INSTANCE.searchPlayers(name).thenCompose(search -> {
            if (search.status() != 200) return java.util.concurrent.CompletableFuture.completedFuture(search);
            String uuid = ProfileText.uuidOf(search.body(), name);
            if (uuid == null) return java.util.concurrent.CompletableFuture.completedFuture((RunsClient.Reply) null);
            return RunsClient.INSTANCE.player(uuid);
        }).whenComplete((reply, error) -> {
            // Null: no runs found for the name. Service errors keep the join quiet.
            List<Component> lines;
            if (error != null) return;
            else if (reply == null || reply.status() == 404) lines = List.of(Component.literal(notTracked(name)));
            else if (reply.status() == 200) lines = withKick(ProfileText.profile(reply.body()), name);
            else return;
            client.execute(() -> {
                if (client.player != null) lines.forEach(client.player::sendSystemMessage);
            });
        });
    }

    /** "§d§l[IQ] §r§7Name isn't tracked by IQ yet. They don't have IQ or are on an old version." */
    public static @NotNull String notTracked(@NotNull String name) {
        return LeaderboardView.PREFIX + "§b" + name + " §7isn't tracked by IQ yet. They don't have IQ or are on an old version.";
    }

    /** The profile with an empty line and a [Kick Name] button before its closing separator. */
    public static @NotNull List<Component> withKick(@NotNull List<Component> profile, @NotNull String name) {
        List<Component> out = new ArrayList<>(profile);
        int at = out.isEmpty() ? 0 : out.size() - 1;
        out.add(at, kickButton(name));
        out.add(at, Component.empty());
        return out;
    }

    static @NotNull MutableComponent kickButton(@NotNull String name) {
        return Component.literal("§c[Kick " + name + "]").withStyle(st -> st
                .withClickEvent(new ClickEvent.RunCommand("/p kick " + name))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Kick " + name + " from your party"))));
    }
}
