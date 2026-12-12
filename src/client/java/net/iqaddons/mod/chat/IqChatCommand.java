package net.iqaddons.mod.chat;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.iqaddons.mod.config.Configuration;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Locale;
import java.util.function.Predicate;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * Members: /iqc &lt;message&gt;, toggle, on, off, help.
 * Staff also get online, reconnect, clear, mute, unmute, ban and unban.
 *
 * Commands a player may not use are hidden from tab completion with {@code requires}; the
 * server checks staff rights again for every moderation frame.
 */
public final class IqChatCommand {
    private static final SuggestionProvider<FabricClientCommandSource> NAMES = (context, builder) -> {
        String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (String name : IqChatManager.INSTANCE.knownNames()) {
            if (name.toLowerCase(Locale.ROOT).startsWith(typed)) builder.suggest(name);
        }
        return builder.buildFuture();
    };

    private IqChatCommand() {}

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        IqChatManager chat = IqChatManager.INSTANCE;
        Predicate<FabricClientCommandSource> member = source -> chat.hasAccess();
        Predicate<FabricClientCommandSource> staff = source -> chat.hasAccess() && chat.isStaff();
        dispatcher.register(literal("iqc").requires(member)
                .executes(ctx -> help(ctx.getSource()))
                .then(literal("help").executes(ctx -> help(ctx.getSource())))
                .then(literal("toggle").executes(ctx -> { chat.toggle(); return 1; }))
                .then(literal("on").executes(ctx -> { chat.setEnabled(true); return 1; }))
                .then(literal("off").executes(ctx -> { chat.setEnabled(false); return 1; }))
                .then(literal("online").requires(staff).executes(ctx -> { chat.requestOnline(); return 1; }))
                .then(literal("reconnect").requires(staff).executes(ctx -> { chat.reconnect(); return 1; }))
                .then(literal("clear").requires(staff).executes(ctx -> { chat.moderate("clear", null, null, null); return 1; }))
                .then(literal("mute").requires(staff)
                        .then(argument("player", StringArgumentType.word()).suggests(NAMES)
                                .then(argument("duration", StringArgumentType.word())
                                        .executes(ctx -> mute(ctx, null))
                                        .then(argument("reason", StringArgumentType.greedyString())
                                                .executes(ctx -> mute(ctx, StringArgumentType.getString(ctx, "reason")))))))
                .then(literal("unmute").requires(staff)
                        .then(argument("player", StringArgumentType.word()).suggests(NAMES)
                                .executes(ctx -> { chat.moderate("unmute", player(ctx), null, null); return 1; })))
                .then(literal("ban").requires(staff)
                        .then(argument("player", StringArgumentType.word()).suggests(NAMES)
                                .executes(ctx -> { chat.moderate("ban", player(ctx), null, null); return 1; })
                                .then(argument("durationOrReason", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            ChatText.DurationAndReason split = ChatText.splitDurationAndReason(
                                                    StringArgumentType.getString(ctx, "durationOrReason"));
                                            chat.moderate("ban", player(ctx), split.duration(), split.reason());
                                            return 1;
                                        }))))
                .then(literal("unban").requires(staff)
                        .then(argument("player", StringArgumentType.word()).suggests(NAMES)
                                .executes(ctx -> { chat.moderate("unban", player(ctx), null, null); return 1; })))
                .then(argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            chat.send(StringArgumentType.getString(ctx, "message"));
                            return 1;
                        })));
    }

    private static String player(CommandContext<FabricClientCommandSource> ctx) {
        return StringArgumentType.getString(ctx, "player");
    }

    private static int mute(CommandContext<FabricClientCommandSource> ctx, String reason) {
        String duration = StringArgumentType.getString(ctx, "duration");
        if (!ChatText.isDuration(duration)) {
            ctx.getSource().sendFeedback(IqChatManager.line().append(Component.literal(
                    "Invalid duration \"" + duration + "\". Use 30s, 10m, 2h, 7d or perm.").withStyle(s -> s.withColor(IqChatManager.ERROR_COLOR))));
            return 0;
        }
        IqChatManager.INSTANCE.moderate("mute", player(ctx), duration, reason);
        return 1;
    }

    private static int help(FabricClientCommandSource source) {
        IqChatManager chat = IqChatManager.INSTANCE;
        source.sendFeedback(IqChatManager.line().append(Component.literal("IQ Chat Commands")
                .withStyle(s -> s.withColor(IqChatManager.NAME_COLOR).withBold(true))));
        entry(source, "/iqc <message>", "send a message");
        entry(source, "/iqc toggle", "send everything you type to IQ Chat (now " + (chat.isToggled() ? "ON" : "OFF") + ")");
        entry(source, "/iqc on | off", "turn IQ Chat on or off (now " + (Configuration.iqChat ? "ON" : "OFF") + ")");
        entry(source, "/iqc help", "this list");
        if (chat.isStaff()) {
            entry(source, "/iqc online", "who is connected");
            entry(source, "/iqc reconnect", "retry the connection now");
            entry(source, "/iqc mute <player> <time> [reason]", "time: 30s, 10m, 2h, 7d, perm");
            entry(source, "/iqc unmute <player>", "lift a mute");
            entry(source, "/iqc ban <player> [time] [reason]", "default: permanent");
            entry(source, "/iqc unban <player>", "lift a ban");
            entry(source, "/iqc clear", "clear the history new players see");
        }
        return 1;
    }

    private static void entry(FabricClientCommandSource source, String command, String description) {
        MutableComponent line = Component.literal(" " + command).withStyle(s -> s.withColor(0xFFFFFF))
                .append(Component.literal(" - " + description).withStyle(s -> s.withColor(IqChatManager.INFO_COLOR)));
        source.sendFeedback(line);
    }
}
