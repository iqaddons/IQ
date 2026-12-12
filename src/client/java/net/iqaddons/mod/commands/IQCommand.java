package net.iqaddons.mod.commands;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.iqaddons.mod.IQKeyBindings;
import net.iqaddons.mod.IQModClient;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.config.loader.EtherwarpConfigLoader;
import net.iqaddons.mod.config.loader.PearlWaypointConfigLoader;
import net.iqaddons.mod.config.loader.PileConfigLoader;
import net.iqaddons.mod.config.loader.CratePriorityConfigLoader;
import net.iqaddons.mod.config.screen.KuudraWaypointEditorStore;
import net.iqaddons.mod.config.screen.KuudraWaypointsScreen;
import net.iqaddons.mod.features.kuudra.waypoints.DpsWaypointFeature;
import net.iqaddons.mod.features.kuudra.waypoints.EtherwarpWaypointsFeature;
import net.iqaddons.mod.features.kuudra.waypoints.PearlWaypointFeature;
import net.iqaddons.mod.features.kuudra.waypoints.SkipWaypointFeature;
import net.iqaddons.mod.features.widgets.CustomSplitsWidget;
import net.iqaddons.mod.features.widgets.FreshersTimerWidget;
import net.iqaddons.mod.hud.HudManager;
import net.iqaddons.mod.manager.BackboneAlertManager;
import net.iqaddons.mod.manager.ChestCounterManager;
import net.iqaddons.mod.manager.KuudraDebugManager;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.iqaddons.mod.manager.NickColorManager;
import net.iqaddons.mod.manager.PersonalBestManager;
import net.iqaddons.mod.manager.PhaseSplitsPBManager;
import net.iqaddons.mod.manager.SupplyStateManager;
import net.iqaddons.mod.manager.pricing.KuudraProfitTrackerManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.profit.ProfitScope;
import net.iqaddons.mod.runs.LeaderboardView;
import net.iqaddons.mod.runs.RunHover;
import net.iqaddons.mod.runs.RunRecorder;
import net.iqaddons.mod.runs.RunsFormat;
import net.iqaddons.mod.runs.RunsClient;
import net.iqaddons.mod.runs.RunsRemoteConfig;
import net.iqaddons.mod.runs.RunsText;
import net.iqaddons.mod.runs.SimulatedRun;
import net.iqaddons.mod.utils.update.ModrinthUpdateChecker;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import com.mojang.blaze3d.Blaze3D;
import java.net.URI;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg;
import static com.mojang.brigadier.arguments.DoubleArgumentType.getDouble;
import static com.mojang.brigadier.arguments.LongArgumentType.getLong;
import static com.mojang.brigadier.arguments.LongArgumentType.longArg;
import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;

public class IQCommand {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String CHAT_SEPARATOR = "§8§m--------------------";
    private static final long PROFIT_RESET_CONFIRM_WINDOW_MS = 10_000L;
    private static ProfitScope pendingProfitResetScope = null;
    private static long pendingProfitResetExpiresAt = 0L;

    private static int reloadNickColors(@NotNull FabricClientCommandSource source) {
        source.sendFeedback(Component.literal("§d§l[IQ] §r§7Fetching nick colors..."));
        NickColorManager.INSTANCE.refreshNow().thenAccept(result -> mc.execute(() -> source.sendFeedback(Component.literal(switch (result.status()) {
            case UPDATED -> "§d§l[IQ] §r§fNick colors updated: §e" + result.nicks() + "§f nicks.";
            case UNCHANGED -> "§d§l[IQ] §r§fNick colors already up to date (§e" + result.nicks() + "§f nicks).";
            case COOLDOWN -> "§d§l[IQ] §r§cWait §e" + (result.retryInMillis() + 999) / 1000 + "s§c before reloading nick colors again.";
            case FAILED -> "§d§l[IQ] §r§cCould not reach the IQ server. Keeping the current nick colors.";
        }))));
        return 1;
    }

    /** /iq nicks toggle [on|off]: animated custom nick colors on this PC (saved; on by default). */
    private static int toggleNickColors(@NotNull FabricClientCommandSource source, boolean on) {
        boolean saved = net.iqaddons.mod.render.text.NickColorsToggle.set(on);
        source.sendFeedback(Component.literal(on
                ? "§d§l[IQ] §r§fCustom nick colors §aON§f."
                : "§d§l[IQ] §r§fCustom nick colors §cOFF§f. Names now show their normal color."));
        if (!saved) source.sendFeedback(Component.literal("§d§l[IQ] §r§cCould not save this choice; it resets on restart."));
        return 1;
    }

    public static void register(@NotNull CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(
                literal("iq")
                        .executes(ctx -> {
                            mc.schedule(() -> IQKeyBindings.openConfigScreen(mc));
                            return 1;
                        })
                        .then(literal("hud")
                                .executes(ctx -> {
                                    mc.schedule(() -> HudManager.get().openEditor());
                                    ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fHUD Editor opened. §dY§f toggles center guides."));
                                    return 1;
                                })
                        )
                        .then(literal("etherwarps").executes(ctx -> openEtherwarpCategories(ctx.getSource())))
                        .then(literal("etherwarp").executes(ctx -> openEtherwarpCategories(ctx.getSource())))
                        .then(literal("waypoints").executes(ctx -> openKuudraWaypoints(ctx.getSource())))
                        .then(literal("updatewaypoints").executes(ctx -> updateWaypointsFromDefaults(ctx.getSource())))
                        .then(literal("reload").executes(ctx -> {
                            mc.schedule(() -> {
                                SupplyStateManager.get().reloadPileLocations(PileConfigLoader.get().reload());
                                CratePriorityConfigLoader.get().reload();

                                IQModClient client = IQModClient.get();
                                if (client != null && client.getFeatureManager() != null) {
                                    reloadWaypointFeatures(client);
                                    return;
                                }

                                EtherwarpConfigLoader.getNewEtherwarpWaypoints().reload();
                                EtherwarpConfigLoader.get().reload();
                                CratePriorityConfigLoader.get().reload();
                            });
                            ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fWaypoints and configs reloaded."));
                            return 1;
                        }))
                        .then(literal("nicks")
                                .then(literal("reload").executes(ctx -> reloadNickColors(ctx.getSource())))
                                .then(literal("toggle")
                                        .executes(ctx -> toggleNickColors(ctx.getSource(), !net.iqaddons.mod.render.text.NickColorsToggle.enabled()))
                                        .then(literal("on").executes(ctx -> toggleNickColors(ctx.getSource(), true)))
                                        .then(literal("off").executes(ctx -> toggleNickColors(ctx.getSource(), false)))))
                        .then(literal("discord").executes(ctx -> {
                            Blaze3D.openUri(URI.create("https://discord.gg/HdhXhCWcW9"));
                            ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fOpening IQ Discord invite..."));
                            return 1;
                        }))
                        .then(literal("updatecheck")
                                .executes(ctx -> {
                                    ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§7Checking Modrinth updates..."));
                                    ModrinthUpdateChecker.INSTANCE.checkNow(true);
                                    return 1;
                                })
                                .then(literal("test").executes(ctx -> {
                                    ModrinthUpdateChecker.INSTANCE.sendTestMessage();
                                    return 1;
                                })))
                        .then(literal("resetchests").executes(ctx -> {
                            ChestCounterManager.get().reset();
                            ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fChest counter reseted."));
                            return 1;
                        }))
                        .then(literal("chests")
                                .executes(ctx -> {
                                    int current = ChestCounterManager.get().getChests();
                                    ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fChest counter: §e" + current + "§7/" + ChestCounterManager.MAX_CHESTS));
                                    ctx.getSource().sendFeedback(Component.literal("§8Use §f/iq chests set <amount>§8 or §f/iq chests reset§8."));
                                    return 1;
                                })
                                .then(literal("set")
                                        .then(argument("amount", integer(0, ChestCounterManager.MAX_CHESTS)).executes(ctx -> {
                                            int amount = getInteger(ctx, "amount");
                                            ChestCounterManager.get().set(amount);
                                            ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fChest counter set to §e" + amount + "§7/" + ChestCounterManager.MAX_CHESTS + "§f."));
                                            return 1;
                                        })))
                                .then(literal("reset").executes(ctx -> {
                                    ChestCounterManager.get().reset();
                                    ctx.getSource().sendFeedback(Component.literal("§d§l[IQ] §r§fChest counter reset to §e0§f."));
                                    return 1;
                                }))
                        )
                        .then(literal("pb")
                                .executes(ctx -> sendPersonalBest(ctx.getSource()))
                                .then(literal("details").executes(ctx -> sendPersonalBestDetails(ctx.getSource()))))
                        .then(literal("pbs").executes(ctx -> sendPhaseSplitsPBs(ctx.getSource())))
                        .then(literal("profit")
                                .executes(ctx -> sendProfitTrackerMode(ctx.getSource()))
                                .then(literal("toggle").executes(ctx -> toggleProfitTrackerMode(ctx.getSource())))
                                .then(literal("session").executes(ctx -> setProfitTrackerMode(ctx.getSource(), ProfitScope.SESSION)))
                                .then(literal("lifetime").executes(ctx -> setProfitTrackerMode(ctx.getSource(), ProfitScope.LIFETIME)))
                                .then(literal("reset")
                                        .then(literal("session").executes(ctx -> requestProfitTrackerReset(ctx.getSource(), ProfitScope.SESSION)))
                                        .then(literal("lifetime").executes(ctx -> requestProfitTrackerReset(ctx.getSource(), ProfitScope.LIFETIME)))
                                        .then(literal("confirm").executes(ctx -> confirmProfitTrackerReset(ctx.getSource())))
                                        .executes(ctx -> requestProfitTrackerReset(ctx.getSource(), KuudraProfitTrackerManager.get().scope()))))
                        .then(literal("kuudradebug")
                                .then(literal("start")
                                        .executes(ctx -> startKuudraDebugAtPlayer(ctx.getSource()))
                                        .then(argument("x", doubleArg())
                                                .then(argument("y", doubleArg())
                                                        .then(argument("z", doubleArg())
                                                                .executes(ctx -> startKuudraDebug(
                                                                        ctx.getSource(),
                                                                        new Vec3(
                                                                                getDouble(ctx, "x"),
                                                                                getDouble(ctx, "y"),
                                                                                getDouble(ctx, "z")
                                                                        )
                                                                ))))))
                                .then(literal("front")
                                        .executes(ctx -> startKuudraDebugInFront(ctx.getSource(), 13.5d))
                                        .then(argument("distance", doubleArg(1.0d, 80.0d))
                                                .executes(ctx -> startKuudraDebugInFront(ctx.getSource(), getDouble(ctx, "distance")))))
                                .then(literal("stop").executes(ctx -> stopKuudraDebug(ctx.getSource()))))
                         .then(literal("updateconfig").executes(ctx -> updateConfigToDefault(ctx.getSource())))
                        .then(literal("points")
                                .executes(ctx -> runsPoints(ctx.getSource(), null))
                                .then(argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> runsPoints(ctx.getSource(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player")))))
                        .then(literal("profile")
                                .executes(ctx -> runsProfile(ctx.getSource(), null))
                                .then(argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .executes(ctx -> runsProfile(ctx.getSource(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player")))))
                        .then(literal("style")
                                .executes(ctx -> runsStyle(ctx.getSource(), null))
                                .then(literal("auto").executes(ctx -> runsStyle(ctx.getSource(), "auto")))
                                .then(literal("daily").executes(ctx -> runsStyle(ctx.getSource(), "daily")))
                                .then(literal("weekly").executes(ctx -> runsStyle(ctx.getSource(), "weekly")))
                                .then(literal("monthly").executes(ctx -> runsStyle(ctx.getSource(), "monthly")))
                                .then(literal("lifetime").executes(ctx -> runsStyle(ctx.getSource(), "lifetime"))))
                        .then(literal("online").requires(src -> RunsClient.INSTANCE.showAdminCommands()).executes(ctx -> iqOnline(ctx.getSource())))
                        .then(leaderboardCommand("lb"))
                        .then(leaderboardCommand("leaderboard"))
                        .then(statsCommand("stats"))
                        .then(literal("runs")
                                .then(literal("ping").requires(src -> RunsClient.INSTANCE.showAdminCommands()).executes(ctx -> runsPing(ctx.getSource())))
                                .then(literal("link")
                                        .then(argument("code", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(ctx -> runsLink(ctx.getSource(),
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "code")))))
                                .then(literal("sim").requires(src -> RunsClient.INSTANCE.showAdminCommands())
                                        .then(literal("clear").executes(ctx -> runsClearSims(ctx.getSource())))
                                        .then(argument("seconds", doubleArg(30.0d, 119.99d))
                                                .executes(ctx -> runsSimulate(ctx.getSource(), getDouble(ctx, "seconds"), false))
                                                .then(literal("verified")
                                                        .executes(ctx -> runsSimulate(ctx.getSource(), getDouble(ctx, "seconds"), true)))))
                                .then(literal("view").requires(src -> RunsClient.INSTANCE.showAdminCommands())
                                        .then(argument("id", longArg(1L))
                                                .executes(ctx -> runsView(ctx.getSource(), getLong(ctx, "id"))))))

        );
    }

    private static final String RUNS_PREFIX = "§d§l[IQ] §r";

    private static void runsReply(@NotNull FabricClientCommandSource source, @NotNull List<Component> lines) {
        mc.execute(() -> lines.forEach(source::sendFeedback));
    }

    private static void runsReply(@NotNull FabricClientCommandSource source, @NotNull String text) {
        runsReply(source, List.of(Component.literal(RUNS_PREFIX + text)));
    }

    private static int runsPing(@NotNull FabricClientCommandSource source) {
        source.sendFeedback(Component.literal(RUNS_PREFIX + "§7Pinging runs service..."));
        runsAsync(source, RunsClient.INSTANCE.ping(), p -> {
            List<Component> out = new ArrayList<>();
            if (!p.up()) {
                out.add(Component.literal(RUNS_PREFIX + "§fRuns service: §cDOWN §7(" + p.error() + ")"));
            } else {
                out.add(Component.literal(RUNS_PREFIX + "§fRuns service: §aUP §7(" + p.latencyMs() + " ms)"
                        + (p.error() != null ? " §c" + p.error() : "")));
                RunsRemoteConfig c = p.config();
                out.add(Component.literal("§fFlags: " + flagText("submit", c.submitEnabled()) + " §7· "
                        + flagText("toast", c.showSubmitToast()) + " §7· "
                        + flagText("leaderboard", c.leaderboardEnabled()) + " §7· "
                        + flagText("rewards", c.rewardsEnabled())));
                out.add(Component.literal("§fAllowed versions: §7"
                        + (p.allowedModVersions().isEmpty() ? "—" : String.join(", ", p.allowedModVersions()))));
                out.add(Component.literal("§fAdmin: " + (p.admin() == null ? "§7unknown (login failed)"
                        : p.admin() ? "§ayes" : "§cno")));
            }
            runsReply(source, out);
        });
        return 1;
    }

    /** Admin: everyone with IQ open (heartbeat in the last 5 minutes); hover a name for its version. */
    private static int iqOnline(@NotNull FabricClientCommandSource source) {
        runsAsync(source, RunsClient.INSTANCE.online(), reply -> {
            if (reply.status() != 200) {
                runsReply(source, reply.status() == 403 ? "§cOnly IQ admins can see this." : runsFailure("Online list", reply));
                return;
            }
            com.google.gson.JsonObject body = reply.body();
            int total = body.has("total") ? body.get("total").getAsInt() : 0;
            List<Component> out = new ArrayList<>();
            out.add(Component.literal(RUNS_PREFIX + "§f" + total + " §7" + (total == 1 ? "player" : "players") + " with IQ online §8(last 5 min)"));
            net.minecraft.network.chat.MutableComponent names = Component.empty();
            int i = 0;
            for (com.google.gson.JsonElement el : body.getAsJsonArray("players")) {
                com.google.gson.JsonObject p = el.getAsJsonObject();
                String name = p.get("name").getAsString();
                String version = p.has("version") && !p.get("version").isJsonNull() ? p.get("version").getAsString() : "unknown version";
                long ago = p.has("seenSecondsAgo") ? p.get("seenSecondsAgo").getAsLong() : 0;
                if (i++ > 0) names.append(Component.literal(", ").withStyle(s -> s.withColor(0xAAAAAA)));
                String hover = version + "\nSeen " + (ago < 60 ? ago + "s" : (ago / 60) + "m") + " ago";
                names.append(Component.literal(name).withStyle(s -> s.withColor(0xFFFFFF)
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal(hover)))));
            }
            if (i > 0) out.add(names);
            if (total > i) out.add(Component.literal("§7...and " + (total - i) + " more"));
            runsReply(source, out);
        });
        return 1;
    }

    /** Runs the handler on the reply; any exception (thrown or from the future) becomes a chat error line. */
    private static <T> void runsAsync(@NotNull FabricClientCommandSource source, @NotNull java.util.concurrent.CompletableFuture<T> future,
                                      @NotNull java.util.function.Consumer<T> handler) {
        future.whenComplete((value, error) -> {
            Throwable failure = error;
            if (failure == null) {
                try {
                    handler.accept(value);
                    return;
                } catch (Throwable t) {
                    failure = t;
                }
            }
            if (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null) failure = failure.getCause();
            String msg = failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName();
            if (msg.length() > 80) msg = msg.substring(0, 80);
            runsReply(source, "§cSomething went wrong: " + msg);
        });
    }

    private static String flagText(String name, boolean on) {
        return (on ? "§a" : "§c") + name + (on ? " ✔" : " ✘");
    }

    private static String runsFailure(@NotNull String what, @NotNull RunsClient.Reply reply) {
        String detail = "";
        if (reply.body().has("error") && reply.body().get("error").isJsonPrimitive()) {
            detail = reply.body().get("error").getAsString();
            if (reply.body().has("reason") && reply.body().get("reason").isJsonPrimitive()) {
                detail += ": " + reply.body().get("reason").getAsString();
            }
        }
        String http = reply.status() == RunsText.NETWORK_ERROR ? "network error" : "HTTP " + reply.status();
        return "§c" + what + " failed: " + http + (detail.isEmpty() ? "" : " (" + detail + ")");
    }

    /** One chat line ("Test run · 50.00s · Verified") whose hover is the run detail. */
    private static void runsCard(@NotNull FabricClientCommandSource source, @NotNull com.google.gson.JsonObject detail) {
        Component line;
        try {
            RunHover.RunData run = RunHover.fromDetail(detail);
            var colors = RunsFormat.Live.INSTANCE;
            String label = run.test() ? "Test run" : "Run #" + (detail.has("id") && detail.get("id").isJsonPrimitive()
                    ? detail.get("id").getAsString() : "?");
            String time = run.officialMs() >= 0
                    ? colors.overall(run.officialMs() / 1000.0) + RunsFormat.secs(run.officialMs()) + "s" : "§7no official time";
            String status = run.status();
            Component hover = RunHover.build(run, colors, java.time.ZoneId.systemDefault());
            line = Component.literal(RUNS_PREFIX + "§f" + label + " §8· " + time + " §8· "
                            + RunsFormat.statusColor(status) + RunsFormat.statusWord(status))
                    .withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(hover)));
        } catch (RuntimeException e) {
            runsReply(source, "§cCould not render run details.");
            return;
        }
        runsReply(source, List.of(line));
    }

    private static int runsLeaderboard(@NotNull FabricClientCommandSource source, @NotNull String period) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        net.iqaddons.mod.runs.RunRecorder.learnTabListColors(); // client thread: rank colors of players in the lobby
        runsAsync(source, RunsClient.INSTANCE.leaderboard(period), reply -> {
            if (reply.status() == 200) {
                runsReply(source, LeaderboardView.lines(period, reply.body(), RunsFormat.Live.INSTANCE,
                        java.time.ZoneId.systemDefault()));
            } else if (reply.status() == 503) {
                runsReply(source, "§cThe leaderboard is not available right now.");
            } else {
                runsReply(source, runsFailure("Leaderboard", reply));
            }
        });
        return 1;
    }

    /** /iq points [player]: Power Ranking profile of this account, or of a ranked player by name. */
    private static int runsPoints(@NotNull FabricClientCommandSource source, String name) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        if (!net.iqaddons.mod.runs.WrSettings.powerRanking()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cPower Ranking is turned off in the Kuudra Leaderboard config."));
            return 0;
        }
        if (name == null) {
            java.util.UUID self = mc.getUser().getProfileId();
            if (self == null) return 0;
            showPoints(source, self.toString(), true);
            return 1;
        }
        if (!name.matches("[A-Za-z0-9_]{2,16}")) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cThat isn't a Minecraft name."));
            return 0;
        }
        runsAsync(source, RunsClient.INSTANCE.searchPlayers(name), reply -> {
            String uuid = reply.status() == 200 ? net.iqaddons.mod.runs.ProfileText.uuidOf(reply.body(), name) : null;
            if (reply.status() == 503) runsReply(source, "§cThe Power Ranking is not available right now.");
            else if (reply.status() != 200) runsReply(source, runsFailure("Player search", reply));
            else if (uuid == null) runsReply(source, "§7" + name + " has no runs on the IQ leaderboard yet.");
            else showPoints(source, uuid, false);
        });
        return 1;
    }

    private static void showPoints(@NotNull FabricClientCommandSource source, @NotNull String uuid, boolean self) {
        runsAsync(source, RunsClient.INSTANCE.player(uuid), reply -> {
            if (reply.status() == 200) runsReply(source, net.iqaddons.mod.runs.ProfileText.points(reply.body()));
            else if (reply.status() == 404) runsReply(source, self ? "§7You have no runs or points yet. Go get a top 10!" : "§7No runs or points yet.");
            else if (reply.status() == 503) runsReply(source, "§cThe Power Ranking is not available right now.");
            else runsReply(source, runsFailure("Points", reply));
        });
    }

    /** /iq profile [player]: Power Ranking, personal best, total runs and the player stats. */
    private static int runsProfile(@NotNull FabricClientCommandSource source, String name) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        if (name == null) {
            java.util.UUID self = mc.getUser().getProfileId();
            if (self == null) return 0;
            showProfile(source, self.toString(), true);
            return 1;
        }
        if (!name.matches("[A-Za-z0-9_]{2,16}")) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cThat isn't a Minecraft name."));
            return 0;
        }
        runsAsync(source, RunsClient.INSTANCE.searchPlayers(name), reply -> {
            String uuid = reply.status() == 200 ? net.iqaddons.mod.runs.ProfileText.uuidOf(reply.body(), name) : null;
            if (reply.status() == 503) runsReply(source, "§cProfiles are not available right now.");
            else if (reply.status() != 200) runsReply(source, runsFailure("Player search", reply));
            else if (uuid == null) runsReply(source, "§7" + name + " has no runs tracked by IQ yet.");
            else showProfile(source, uuid, false);
        });
        return 1;
    }

    private static void showProfile(@NotNull FabricClientCommandSource source, @NotNull String uuid, boolean self) {
        runsAsync(source, RunsClient.INSTANCE.player(uuid), reply -> {
            if (reply.status() == 200) runsReply(source, net.iqaddons.mod.runs.ProfileText.profile(reply.body()));
            else if (reply.status() == 404) runsReply(source, self ? "§7Nothing tracked yet. Finish an Infernal with IQ and check again!" : "§7No runs tracked by IQ yet.");
            else if (reply.status() == 503) runsReply(source, "§cProfiles are not available right now.");
            else runsReply(source, runsFailure("Profile", reply));
        });
    }

    /** /iq style [category|auto]: which held record's nick color and icon to show. */
    private static int runsStyle(@NotNull FabricClientCommandSource source, String choice) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        if (choice == null) {
            runsAsync(source, RunsClient.INSTANCE.rewardState(), reply -> {
                if (reply.status() == 200) runsReply(source, net.iqaddons.mod.runs.ProfileText.style(reply.body()));
                else runsReply(source, runsFailure("Style", reply));
            });
            return 1;
        }
        runsAsync(source, RunsClient.INSTANCE.chooseReward("auto".equals(choice) ? null : choice), reply -> {
            if (reply.status() == 200) {
                runsReply(source, List.of(net.iqaddons.mod.runs.ProfileText.changed(reply.body())));
                net.iqaddons.mod.manager.NickColorManager.INSTANCE.refreshNow();
            } else if (reply.status() == 409) {
                String label = Character.toUpperCase(choice.charAt(0)) + choice.substring(1);
                runsReply(source, "§cYou don't hold the " + label + " record right now.");
            } else if (reply.status() == 429) {
                runsReply(source, "§cToo many changes. Try again later.");
            } else {
                runsReply(source, runsFailure("Style", reply));
            }
        });
        return 1;
    }

    private static int runsCompletions(@NotNull FabricClientCommandSource source, @NotNull String period) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        if (!net.iqaddons.mod.runs.WrSettings.completions()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cCompletions is turned off in the Kuudra Leaderboard config."));
            return 0;
        }
        runsAsync(source, RunsClient.INSTANCE.completions(period), reply -> {
            if (reply.status() == 200) {
                runsReply(source, LeaderboardView.completionLines(period, reply.body()));
            } else if (reply.status() == 503) {
                runsReply(source, "§cThe leaderboard is not available right now.");
            } else {
                runsReply(source, runsFailure("Completions", reply));
            }
        });
        return 1;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> leaderboardCommand(@NotNull String name) {
        var lb = literal(name)
                .requires(src -> RunsClient.INSTANCE.config().leaderboardEnabled() || RunsClient.INSTANCE.isAdmin())
                .executes(ctx -> runsLeaderboard(ctx.getSource(), "daily"));
        for (String period : LeaderboardView.PERIODS) {
            lb.then(literal(period).executes(ctx -> runsLeaderboard(ctx.getSource(), period)));
        }
        var completions = literal("completions").executes(ctx -> runsCompletions(ctx.getSource(), "daily"));
        for (String period : LeaderboardView.COMPLETION_PERIODS) {
            completions.then(literal(period).executes(ctx -> runsCompletions(ctx.getSource(), period)));
        }
        lb.then(completions);
        lb.then(statsCommand("stats"));
        return lb;
    }

    /** /iq lb stats [stat] and /iq stats [stat]: all-time player stats rankings. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> statsCommand(@NotNull String name) {
        var stats = literal(name)
                .requires(src -> RunsClient.INSTANCE.config().leaderboardEnabled() || RunsClient.INSTANCE.isAdmin())
                .executes(ctx -> runsStats(ctx.getSource(), net.iqaddons.mod.runs.StatsView.STATS.getFirst()));
        for (var stat : net.iqaddons.mod.runs.StatsView.STATS) {
            stats.then(literal(stat.word()).executes(ctx -> runsStats(ctx.getSource(), stat)));
        }
        return stats;
    }

    private static int runsStats(@NotNull FabricClientCommandSource source, @NotNull net.iqaddons.mod.runs.StatsView.Stat stat) {
        if (!net.iqaddons.mod.runs.WrSettings.enabled()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cKuudra Leaderboard is turned off in the config."));
            return 0;
        }
        if (!net.iqaddons.mod.runs.WrSettings.playerStats()) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cPlayer Stats is turned off in the Kuudra Leaderboard config."));
            return 0;
        }
        runsAsync(source, RunsClient.INSTANCE.stats(stat.key()), reply -> {
            if (reply.status() == 200) runsReply(source, net.iqaddons.mod.runs.StatsView.lines(stat, reply.body()));
            else if (reply.status() == 503) runsReply(source, "§cThe stats are not available right now.");
            else runsReply(source, runsFailure("Stats", reply));
        });
        return 1;
    }

    private static int runsSimulate(@NotNull FabricClientCommandSource source, double seconds, boolean verified) {
        if (mc.player == null) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§cJoin a world first."));
            return 0;
        }
        long totalMs = Math.round(seconds * 1000.0);
        long now = System.currentTimeMillis();
        var user = mc.getUser();
        var payload = SimulatedRun.build(totalMs, now, RunRecorder.INSTANCE.lastParty(), user.getProfileId(),
                user.getName(), RunRecorder.modVersion(), now);
        source.sendFeedback(Component.literal(String.format(Locale.ROOT,
                RUNS_PREFIX + "§7Simulated run sent (%.2fs)%s...", totalMs / 1000.0, verified ? " with SimBot" : "")));
        runsAsync(source, RunsClient.INSTANCE.simulate(payload, verified), reply -> {
            if (reply.status() == 200) runsCard(source, reply.body());
            else runsReply(source, runsFailure("Simulation", reply));
        });
        return 1;
    }

    private static int runsView(@NotNull FabricClientCommandSource source, long id) {
        runsAsync(source, RunsClient.INSTANCE.runDetail(id), reply -> {
            if (reply.status() == 200) runsCard(source, reply.body());
            else runsReply(source, runsFailure("Run lookup", reply));
        });
        return 1;
    }

    private static int runsLink(@NotNull FabricClientCommandSource source, @NotNull String rawCode) {
        String code = RunsText.normalizeLinkCode(rawCode);
        if (code == null) {
            source.sendFeedback(Component.literal(RUNS_PREFIX + "§c" + RunsText.LINK_INVALID));
            return 0;
        }
        source.sendFeedback(Component.literal(RUNS_PREFIX + "§7Linking your Discord account..."));
        runsAsync(source, RunsClient.INSTANCE.link(code), reply -> {
            String message = RunsText.linkMessage(reply.status());
            if (message == null) runsReply(source, runsFailure("Link", reply));
            else runsReply(source, (reply.status() == 200 ? "§a" : "§c") + message);
        });
        return 1;
    }

    private static int runsClearSims(@NotNull FabricClientCommandSource source) {
        runsAsync(source, RunsClient.INSTANCE.clearSims(), reply -> {
            if (reply.status() == 200) {
                String n = reply.body().has("deleted") ? reply.body().get("deleted").getAsString() : "?";
                runsReply(source, "§fDeleted §e" + n + "§f test run(s).");
            } else {
                runsReply(source, runsFailure("Clear", reply));
            }
        });
        return 1;
    }

    private static int startKuudraDebugAtPlayer(@NotNull FabricClientCommandSource source) {
        if (mc.player == null) {
            source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7cCannot start Kuudra debug without a player."));
            return 0;
        }

        return startKuudraDebug(source, mc.player.position());
    }

    private static int startKuudraDebugInFront(@NotNull FabricClientCommandSource source, double distance) {
        if (mc.player == null) {
            source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7cCannot start Kuudra debug without a player."));
            return 0;
        }

        Vec3 look = mc.player.getLookAngle();
        Vec3 horizontalLook = new Vec3(look.x, 0.0d, look.z);
        if (horizontalLook.lengthSqr() <= 1.0E-4) {
            horizontalLook = new Vec3(0.0d, 0.0d, 1.0d);
        }

        Vec3 pos = mc.player.position().add(horizontalLook.normalize().scale(distance));
        return startKuudraDebug(source, pos);
    }

    private static int startKuudraDebug(@NotNull FabricClientCommandSource source, @NotNull Vec3 kuudraPosition) {
        boolean started = KuudraStateManager.get().beginDebugBossPhase(kuudraPosition);
        if (!started) {
            source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7cCannot start debug while a real Kuudra run is active."));
            return 0;
        }

        source.sendFeedback(Component.literal(String.format(
                Locale.ROOT,
                "\u00A7d\u00A7l[IQ] \u00A7r\u00A7aKuudra debug started at \u00A7f%.1f %.1f %.1f\u00A7a.",
                kuudraPosition.x,
                kuudraPosition.y,
                kuudraPosition.z
        )));
        source.sendFeedback(Component.literal("\u00A78Use \u00A7f/iq kuudradebug stop\u00A78 to stop the simulation."));
        return 1;
    }

    private static int stopKuudraDebug(@NotNull FabricClientCommandSource source) {
        boolean stopped = KuudraStateManager.get().endDebugBossPhase();
        if (!stopped) {
            source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7cKuudra debug is not active."));
            return 0;
        }

        source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7fKuudra debug stopped."));
        return 1;
    }

    private static int updateConfigToDefault(@NotNull FabricClientCommandSource source) {
        mc.schedule(() -> {
            try {
                Path configDir = FabricLoader.getInstance().getConfigDir().resolve("iq");
                
                // Delete config files to force reload from defaults
                Path[] configFiles = {
                    configDir.resolve("crate_priority.json"),
                    configDir.resolve("custom_waypoints.json"),
                    configDir.resolve("new_etherwarp_waypoints.json"),
                    configDir.resolve("new_pearl_waypoints.json")
                };
                
                for (Path file : configFiles) {
                    if (Files.exists(file)) {
                        Files.delete(file);
                    }
                }
                
                // Reload all configs from defaults
                CratePriorityConfigLoader.get().reload();
                PearlWaypointConfigLoader.get().reload();
                SupplyStateManager.get().reloadPileLocations(PileConfigLoader.get().reload());
                EtherwarpConfigLoader.getNewEtherwarpWaypoints().reload();
                EtherwarpConfigLoader.get().reload();
                
                // Reload feature managers if available
                IQModClient client = IQModClient.get();
                if (client != null && client.getFeatureManager() != null) {
                    reloadWaypointFeatures(client);
                }
            } catch (Exception e) {
                source.sendFeedback(Component.literal("§d§l[IQ] §r§cFailed to update configs: " + e.getMessage()));
            }
        });
        source.sendFeedback(Component.literal("§d§l[IQ] §r§fConfig files updated to default successfully."));
        return 1;
    }

    private static int openEtherwarpCategories(@NotNull FabricClientCommandSource source) {
        mc.schedule(() -> mc.gui.setScreen(new KuudraWaypointsScreen(mc.gui.screen())));
        source.sendFeedback(Component.literal("§d§l[IQ] §r§fOpening Etherwarp categories..."));
        return 1;
    }

    private static int openKuudraWaypoints(@NotNull FabricClientCommandSource source) {
        mc.schedule(() -> mc.gui.setScreen(new KuudraWaypointsScreen(mc.gui.screen())));
        source.sendFeedback(Component.literal("\u00A7d\u00A7l[IQ] \u00A7r\u00A7fOpening Kuudra Waypoints..."));
        return 1;
    }

    private static int updateWaypointsFromDefaults(@NotNull FabricClientCommandSource source) {
        mc.schedule(() -> {
            try {
                KuudraWaypointEditorStore store = new KuudraWaypointEditorStore();
                store.load();
                store.updateWaypointsFromBundledDefaults();
                source.sendFeedback(Component.literal("§d§l[IQ] §r§fWaypoints updated. §7Custom waypoints were preserved."));
            } catch (Exception e) {
                source.sendFeedback(Component.literal("§d§l[IQ] §r§cFailed to update waypoints: " + e.getMessage()));
            }
        });
        return 1;
    }

    private static void reloadWaypointFeatures(@NotNull IQModClient client) {
        PearlWaypointFeature pearlFeature = client.getFeatureManager().get(PearlWaypointFeature.class);
        if (pearlFeature != null) {
            pearlFeature.reloadConfig();
        }

        EtherwarpWaypointsFeature etherwarpFeature = client.getFeatureManager().get(EtherwarpWaypointsFeature.class);
        if (etherwarpFeature != null) {
            etherwarpFeature.reloadConfig();
        }

        DpsWaypointFeature dpsFeature = client.getFeatureManager().get(DpsWaypointFeature.class);
        if (dpsFeature != null) {
            dpsFeature.reloadConfig();
        }

        SkipWaypointFeature skipFeature = client.getFeatureManager().get(SkipWaypointFeature.class);
        if (skipFeature != null) {
            skipFeature.reloadConfig();
        }
    }

    private static int sendProfitTrackerMode(@NotNull FabricClientCommandSource source) {
        ProfitScope scope = KuudraProfitTrackerManager.get().scope();
        source.sendFeedback(Component.literal("§d§l[IQ] §r§fKuudra Profit Tracker mode: §e" + scope.name()));
        source.sendFeedback(Component.literal("§8Use §f/iq profit toggle§8, §f/iq profit session§8, §f/iq profit lifetime§8 or edit Display Options inside IQ Config."));
        return 1;
    }

    private static int toggleProfitTrackerMode(@NotNull FabricClientCommandSource source) {
        ProfitScope scope = KuudraProfitTrackerManager.get().toggleScope();
        source.sendFeedback(Component.literal("§d§l[IQ] §r§fKuudra Profit Tracker mode changed to §e" + scope.name() + "§f."));
        return 1;
    }

    private static int setProfitTrackerMode(@NotNull FabricClientCommandSource source, @NotNull ProfitScope scope) {
        KuudraProfitTrackerManager.get().setScope(scope);
        source.sendFeedback(Component.literal("§d§l[IQ] §r§fKuudra Profit Tracker mode set to §e" + scope.name() + "§f."));
        return 1;
    }

    private static int requestProfitTrackerReset(@NotNull FabricClientCommandSource source, @NotNull ProfitScope scope) {
        pendingProfitResetScope = scope;
        pendingProfitResetExpiresAt = System.currentTimeMillis() + PROFIT_RESET_CONFIRM_WINDOW_MS;

        source.sendFeedback(Component.literal("§d§l[IQ] §r§eConfirm reset of Kuudra Profit Tracker §6"
                + scope.name() + "§e data."));
        source.sendFeedback(createProfitResetConfirmButton(scope));
        return 1;
    }

    private static int confirmProfitTrackerReset(@NotNull FabricClientCommandSource source) {
        if (pendingProfitResetScope == null || System.currentTimeMillis() > pendingProfitResetExpiresAt) {
            clearPendingProfitReset();
            source.sendFeedback(Component.literal("§d§l[IQ] §r§cNo pending profit reset. Run §f/iq profit reset§c again first."));
            return 0;
        }

        ProfitScope scope = pendingProfitResetScope;
        clearPendingProfitReset();
        resetProfitTracker(source, scope);
        return 1;
    }

    private static void clearPendingProfitReset() {
        pendingProfitResetScope = null;
        pendingProfitResetExpiresAt = 0L;
    }

    private static void resetProfitTracker(@NotNull FabricClientCommandSource source, @NotNull ProfitScope scope) {
        KuudraProfitTrackerManager manager = KuudraProfitTrackerManager.get();
        if (scope == ProfitScope.SESSION) manager.resetSession();
        else manager.resetLifetime();

        source.sendFeedback(Component.literal("§d§l[IQ] §r§fKuudra Profit Tracker §e" + scope.name() + "§f data reset."));
    }

    private static @NotNull Component createProfitResetConfirmButton(@NotNull ProfitScope scope) {
        return Component.literal("§8[§cConfirm reset " + scope.name() + "§8]")
                .withStyle(style -> style
                        .withClickEvent(new ClickEvent.RunCommand("/iq profit reset confirm"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                                "§cClick to reset only " + scope.name() + " profit data."
                        ))));
    }

    private static int sendPersonalBest(@NotNull FabricClientCommandSource source) {
        PersonalBestManager personalBestManager = PersonalBestManager.get();
        if (!personalBestManager.hasPersonalBest()) {
            source.sendFeedback(Component.literal("§d§l[IQ] §r§7No Personal Best recorded yet."));
            return 0;
        }

        Map<KuudraPhase, Long> splits = personalBestManager.getSplitsMillis();

        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        source.sendFeedback(Component.literal("§d§l[IQ] §aPersonal Best §7> §9"
                + formatSeconds(personalBestManager.getBestTimeMillis())
                + " §8(Tier " + personalBestManager.getTier().getDisplayName() + ")"));
        source.sendFeedback(Component.literal("§aDate: §f" + formatPbDate(personalBestManager.getRecordedAtEpochMillis())
                + " §7- §aHour: §f" + formatPbHour(personalBestManager.getRecordedAtEpochMillis())));
        source.sendFeedback(Component.empty());
        source.sendFeedback(Component.literal("§b§lSplits:"));
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            sendCompactSplitLine(source, splits, phase);
        }
        source.sendFeedback(Component.empty());
        source.sendFeedback(createPersonalBestDetailsButton());
        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        return 1;
    }

    private static int sendPersonalBestDetails(@NotNull FabricClientCommandSource source) {
        PersonalBestManager personalBestManager = PersonalBestManager.get();
        if (!personalBestManager.hasPersonalBest()) {
            source.sendFeedback(Component.literal("§d§l[IQ] §r§7No Personal Best recorded yet."));
            return 0;
        }

        Map<KuudraPhase, Long> splits = personalBestManager.getSplitsMillis();
        List<net.iqaddons.mod.model.PersonalBest.SupplyTiming> supplyTimings = personalBestManager.getSupplyTimings().stream()
                .sorted(Comparator.comparingInt(net.iqaddons.mod.model.PersonalBest.SupplyTiming::currentSupply))
                .toList();
        List<net.iqaddons.mod.model.PersonalBest.FreshTiming> freshTimings = personalBestManager.getFreshTimings();

        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        source.sendFeedback(Component.literal("§d§l[IQ] §aPersonal Best §7> §9"
                + formatSeconds(personalBestManager.getBestTimeMillis())
                + " §8(Tier " + personalBestManager.getTier().getDisplayName() + ")"));
        source.sendFeedback(Component.literal("§aDate: §f" + formatPbDate(personalBestManager.getRecordedAtEpochMillis())
                + " §7- §aHour: §f" + formatPbHour(personalBestManager.getRecordedAtEpochMillis())));
        source.sendFeedback(Component.empty());

        source.sendFeedback(Component.literal("§b§lSplits:"));
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            sendCompactSplitLine(source, splits, phase);
        }
        source.sendFeedback(Component.empty());

        source.sendFeedback(Component.literal("§b§lSupply Times §8[§a" + supplyTimings.size() + "§8/§a6§8]"));
        if (supplyTimings.isEmpty()) {
            source.sendFeedback(Component.literal("  §8-"));
        } else {
            for (net.iqaddons.mod.model.PersonalBest.SupplyTiming timing : supplyTimings) {
                source.sendFeedback(Component.literal("  §3" + timing.playerName()
                        + " §8(§7" + timing.currentSupply() + "§8/§76§8) "
                        + getSupplyTimeColor(timing.seconds())
                        + String.format(Locale.ROOT, "%.2fs", timing.seconds())));
            }
        }

        source.sendFeedback(Component.empty());
        source.sendFeedback(Component.literal("§b§lFresh Times §8[§e" + freshTimings.size() + "§8]"));
        if (freshTimings.isEmpty()) {
            source.sendFeedback(Component.literal("  §8-"));
        } else {
            for (net.iqaddons.mod.model.PersonalBest.FreshTiming timing : freshTimings) {
                source.sendFeedback(Component.literal("  §3" + timing.playerName() + " §8- "
                        + FreshersTimerWidget.getTimeColor(timing.seconds()) + "§l"
                        + String.format(Locale.ROOT, "%.2fs", timing.seconds())));
            }
        }

        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        return 1;
    }

    private static int sendPhaseSplitsPBs(@NotNull FabricClientCommandSource source) {
        PhaseSplitsPBManager pbManager = PhaseSplitsPBManager.get();
        if (!pbManager.hasAnyPB()) {
            source.sendFeedback(Component.literal("§d§l[IQ] §r§7No Phase Split PBs recorded yet. Complete a T5 Infernal run!"));
            return 0;
        }

        Map<KuudraPhase, Long> splits = pbManager.getAllSplits();
        Integer buildFreshCount = pbManager.getBuildPbFreshCount();

        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        source.sendFeedback(Component.literal("§d§l[IQ] §aSplits Personal Best §8(Tier Infernal)"));

        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            sendPbPhaseLine(source, splits, phase, buildFreshCount);
        }

        source.sendFeedback(Component.literal(CHAT_SEPARATOR));
        return 1;
    }

    private static void sendCompactSplitLine(
            @NotNull FabricClientCommandSource source,
            @NotNull Map<KuudraPhase, Long> splits,
            @NotNull KuudraPhase phase
    ) {
        long millis = splits.getOrDefault(phase, 0L);
        String phaseColor = getPhaseSplitColor(phase);
        String value = millis > 0 ? getKuudraSplitTimeColor(millis, phase) + formatSeconds(millis) : "§8-";
        source.sendFeedback(Component.literal("  " + phaseColor + phase.getDisplayName() + " §8> " + value));
    }

    private static @NotNull Component createPersonalBestDetailsButton() {
        return Component.literal("§8[§bShow detailed info§8]")
                .withStyle(style -> style
                        .withClickEvent(new ClickEvent.RunCommand("/iq pb details"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                                "§fClick to see full run info: §bSupply Times §fand §eFresh Times§f."
                        ))));
    }

    private static void sendPbPhaseLine(
            @NotNull FabricClientCommandSource source,
            @NotNull Map<KuudraPhase, Long> splits,
            @NotNull KuudraPhase phase,
            Integer buildFreshCount
    ) {
        long millis = splits.getOrDefault(phase, 0L);
        String phaseColor = getPhaseSplitColor(phase);
        String timeStr = millis > 0 ? getKuudraSplitTimeColor(millis, phase) + formatSeconds(millis) : "§8-";

        String phaseLabel = phase.getDisplayName();
        if (phase == KuudraPhase.BUILD && buildFreshCount != null) {
            phaseLabel += " §8(§a" + buildFreshCount + "§8)";
        }

        source.sendFeedback(Component.literal("  " + phaseColor + phaseLabel + " §8> " + timeStr));
    }

    private static @NotNull String getKuudraSplitTimeColor(long millis, @NotNull KuudraPhase phase) {
        return CustomSplitsWidget.getSplitColor(millis / 1000.0, phase);
    }

    private static @NotNull String getSupplyTimeColor(double seconds) {
        return RunsFormat.supplyTimeColor(seconds);
    }

    private static @NotNull String getPhaseSplitColor(@NotNull KuudraPhase phase) {
        return RunsFormat.phaseSplitColor(phase);
    }

    private static @NotNull String formatSeconds(long millis) {
        return String.format(Locale.ROOT, "%.2fs", millis / 1000.0);
    }

    private static @NotNull String formatPbDate(long epochMillis) {
        if (epochMillis <= 0) {
            return "--/--/----";
        }

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy");
        return formatter.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()));
    }

    private static @NotNull String formatPbHour(long epochMillis) {
        if (epochMillis <= 0) {
            return "--:--:--";
        }

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("HH:mm:ss");
        return formatter.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()));
    }
}

