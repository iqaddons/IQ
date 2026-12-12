package net.iqaddons.mod.chat;

import com.google.gson.JsonObject;
import lombok.extern.slf4j.Slf4j;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.iqaddons.mod.IQConstants;
import net.iqaddons.mod.IQModClient;
import net.iqaddons.mod.config.Configuration;
import net.iqaddons.mod.render.text.NickStyles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Minecraft side of IQ Chat: owns the {@link IqChatConnection}, turns server frames into chat
 * lines, handles toggle mode and follows the "IQ Chat" config switch.
 *
 * Network work happens on the connection's own thread; this class only touches the game from
 * the client thread (through {@link Minecraft#execute}).
 */
@Slf4j
public final class IqChatManager implements IqChatConnection.Listener {
    public static final IqChatManager INSTANCE = new IqChatManager();

    public static final String DEFAULT_URL = "wss://license.kuudra.net/chat";
    /** Glyphs of the iq:default font (assets/iq/font/default.json): the IQ cube and the Discord logo. */
    public static final String ICON_GLYPH = "\ue001";
    public static final String DISCORD_GLYPH = "\ue002";
    private static final FontDescription ICON_FONT = new FontDescription.Resource(IQConstants.IQ_FONT_IDENTIFIER);
    // Lavender palette, so IQ Chat lines never look like Hypixel's white/gray chat.
    public static final int DISCORD_COLOR = 0x8EA1F7;
    public static final int NAME_COLOR = 0xE4D7FF;
    public static final int SEPARATOR_COLOR = 0x8A6BD1;
    public static final int TEXT_COLOR = 0xD2C2FF;
    public static final int STAFF_COLOR = 0xFFC266;
    public static final int INFO_COLOR = 0x9C8FBF;
    public static final int ERROR_COLOR = 0xFF6B8A;
    private static final int MAX_RECENT_NAMES = 50;
    private static final String NO_LICENSE_TEXT = "IQ Chat is not available right now. Try again later.";
    private static final String TURNED_OFF_TEXT = "IQ Chat is turned off. Use /iqc on to turn it on.";

    private final Minecraft mc = Minecraft.getInstance();
    private IqChatConnection connection;
    /** Test hook: receives every chat line instead of (in addition to) the chat HUD. */
    private volatile Consumer<Component> sink;

    // Client-thread state.
    private boolean toggled;
    private long lastSentAt;
    private long lastShownTimestamp;
    private boolean connectedOnce;
    private boolean welcomedBefore;
    private boolean outageShown;
    private boolean authFailureShown;
    private int tickCounter;
    private boolean staff;
    private String ownName = "";
    private final LinkedHashSet<String> recentNames = new LinkedHashSet<>();
    private List<IqChatConnection.OnlinePlayer> online = List.of();

    private IqChatManager() {}

    public void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++tickCounter % 20 == 0) syncWithConfig();
        });
        ClientSendMessageEvents.ALLOW_CHAT.register(this::allowVanillaChat);
    }

    public synchronized void shutdown() {
        if (connection != null) connection.shutdown();
        connection = null;
    }

    /**
     * Connects once the player is in a world, and disconnects when the option is turned off.
     */
    private void syncWithConfig() {
        boolean allowed = Configuration.iqChat && hasAccess();
        boolean wanted = allowed && (mc.player != null || connectedOnce);
        boolean running = connection != null && connection.isRunning();
        if (wanted && !running) {
            start();
        } else if (!allowed && running) {
            stopConnection();
            if (toggled) {
                toggled = false;
                show(info("IQ Chat was turned off; chat messages go to the server again."));
            }
        }
    }

    /** IQ Chat is open to every IQ user. */
    public boolean hasAccess() {
        return true;
    }

    /** The public build has no license to send. */
    private static JsonObject licenseFrame() {
        return null;
    }

    private synchronized void start() {
        if (connection == null) {
            URI uri = URI.create(System.getProperty("iq.chat.url", DEFAULT_URL));
            String version = FabricLoader.getInstance().getModContainer("iqaddons")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
            connection = new IqChatConnection(uri, authenticator(), this, "IQ/" + version);
        }
        connectedOnce = true;
        connection.start();
    }

    private synchronized void stopConnection() {
        if (connection != null) connection.stop();
    }

    /**
     * Mojang session login: join a serverId derived from the server's challenge with the game's
     * own access token (which never leaves this machine), then tell the server our name.
     * {@code -Diq.chat.devName=Name} switches to the dev login of a local test server.
     */
    private IqChatConnection.Authenticator authenticator() {
        String devName = System.getProperty("iq.chat.devName");
        if (devName != null) {
            String devUuid = System.getProperty("iq.chat.devUuid",
                    UUID.nameUUIDFromBytes(("iq-dev:" + devName).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
            return challenge -> {
                JsonObject frame = new JsonObject();
                frame.addProperty("t", "dev");
                frame.addProperty("name", devName);
                frame.addProperty("uuid", devUuid);
                return frame;
            };
        }
        return new IqChatConnection.Authenticator() {
            @Override
            public JsonObject login(String challenge) throws Exception {
                User user = mc.getUser();
                mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), ChatText.mojangServerId(challenge));
                JsonObject frame = new JsonObject();
                frame.addProperty("t", "auth");
                frame.addProperty("name", user.getName());
                JsonObject license = licenseFrame();
                if (license != null) frame.add("license", license);
                return frame;
            }

            @Override
            public JsonObject license() {
                return licenseFrame();
            }
        };
    }

    // ---- commands (client thread) ------------------------------------------------------------

    public boolean isToggled() { return toggled; }
    public boolean isStaff() { return staff; }

    public IqChatConnection.State state() {
        IqChatConnection current = connection;
        return current == null ? IqChatConnection.State.STOPPED : current.state();
    }

    /** Names for tab completion: online players and recent speakers. */
    public List<String> knownNames() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (IqChatConnection.OnlinePlayer player : online) names.add(player.name());
        synchronized (recentNames) { names.addAll(recentNames); }
        return new ArrayList<>(names);
    }

    /** Sends a message typed by the player; returns false (and explains why) when it cannot. */
    public boolean send(String raw) {
        if (!hasAccess()) {
            show(error(NO_LICENSE_TEXT));
            return false;
        }
        if (!Configuration.iqChat) {
            show(error(TURNED_OFF_TEXT));
            return false;
        }
        String text = ChatText.sanitize(raw);
        if (text.isEmpty()) return false;
        if (text.length() > ChatText.MAX_LENGTH) {
            show(error("Message too long (" + text.length() + "/" + ChatText.MAX_LENGTH + " characters)."));
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastSentAt < ChatText.MIN_GAP_MILLIS) {
            show(error("Slow down! Wait a moment before sending again."));
            return false;
        }
        IqChatConnection current = connection;
        if (current == null || !current.say(text)) {
            show(error(notConnectedText()));
            return false;
        }
        lastSentAt = now;
        return true;
    }

    public void toggle() {
        toggled = !toggled;
        if (toggled) {
            show(info("Toggle ON: everything you type goes to IQ Chat. Use /iqc toggle to go back."));
            if (!state().equals(IqChatConnection.State.READY)) show(error(notConnectedText()));
        } else {
            show(info("Toggle OFF: chat messages go to the server again."));
        }
    }

    public void requestOnline() {
        IqChatConnection current = connection;
        if (current == null || !current.requestOnline()) show(error(notConnectedText()));
    }

    public void moderate(String action, String target, String duration, String reason) {
        if (!staff) {
            show(error("Only IQ Chat staff can use /iqc " + action + "."));
            return;
        }
        IqChatConnection current = connection;
        if (current == null || !current.moderate(action, target, duration, reason)) show(error(notConnectedText()));
    }

    /** /iqc on and /iqc off: the same switch as General > IQ Chat in /iq, saved right away. */
    public void setEnabled(boolean enabled) {
        if (enabled && !hasAccess()) {
            show(error(NO_LICENSE_TEXT));
            return;
        }
        if (Configuration.iqChat == enabled) {
            show(info(enabled ? "IQ Chat is already on." : "IQ Chat is already off."));
            return;
        }
        Configuration.iqChat = enabled;
        IQModClient instance = IQModClient.getInstance();
        if (instance != null) instance.saveMainConfig();
        syncWithConfig();
        show(info(enabled ? "IQ Chat turned on. Connecting..." : "IQ Chat turned off. Use /iqc on to turn it back on."));
    }

    public void reconnect() {
        if (!Configuration.iqChat) {
            show(error(TURNED_OFF_TEXT));
            return;
        }
        IqChatConnection current = connection;
        if (current == null) {
            start();
        } else {
            current.reconnectNow();
        }
        show(info("Reconnecting to IQ Chat..."));
    }

    private String notConnectedText() {
        IqChatConnection current = connection;
        if (!hasAccess()) return NO_LICENSE_TEXT;
        if (!Configuration.iqChat) return TURNED_OFF_TEXT;
        if (current == null) return "IQ Chat is not connected yet.";
        long retry = current.retryInMillis();
        return retry > 0
                ? "IQ Chat is not connected. Retrying in " + Math.max(1, retry / 1000) + "s (/iqc reconnect to retry now)."
                : "IQ Chat is still connecting...";
    }

    /** Toggle mode: plain chat goes to IQ Chat instead of the server. Never leaks to the server. */
    private boolean allowVanillaChat(String message) {
        if (!toggled) return true;
        send(message);
        return false;
    }

    // ---- connection callbacks (iq-chat thread) ----------------------------------------------

    @Override
    public void onWelcome(IqChatConnection.Welcome welcome) {
        mc.execute(() -> {
            staff = welcome.staff();
            ownName = welcome.name();
            // The server also sends recent history; it is not shown on purpose: joining starts clean.
            if (outageShown) {
                show(info("Reconnected to IQ Chat."));
            } else if (!welcomedBefore) {
                show(info("Connected to IQ Chat. Type /iqc <message> to talk!"));
                show(info("If you want to disable it just use /iqc off :)"));
            }
            welcomedBefore = true;
            outageShown = false;
            authFailureShown = false;
        });
    }

    @Override
    public void onMessage(IqChatConnection.ChatMessage message) {
        mc.execute(() -> showMessage(message, true));
    }

    @Override
    public void onSystem(String text) {
        mc.execute(() -> show(line().append(Component.literal(text).withStyle(s -> s.withColor(STAFF_COLOR)))));
    }

    @Override
    public void onError(String code, String text, long retryMillis) {
        String suffix = "RATE_LIMIT".equals(code) && retryMillis > 0 ? " (" + String.format(Locale.ROOT, "%.1f", retryMillis / 1000.0) + "s)" : "";
        mc.execute(() -> show(error(text + suffix)));
    }

    @Override
    public void onOnline(List<IqChatConnection.OnlinePlayer> players, int total) {
        mc.execute(() -> {
            online = List.copyOf(players);
            MutableComponent message = line().append(Component.literal(total + " online: ").withStyle(s -> s.withColor(INFO_COLOR)));
            for (int i = 0; i < players.size(); i++) {
                IqChatConnection.OnlinePlayer player = players.get(i);
                if (i > 0) message.append(Component.literal(", ").withStyle(s -> s.withColor(INFO_COLOR)));
                message.append(Component.literal(player.name()).withStyle(s -> s.withColor(player.staff() ? STAFF_COLOR : NAME_COLOR)));
            }
            if (total > players.size()) message.append(Component.literal(" and " + (total - players.size()) + " more").withStyle(s -> s.withColor(INFO_COLOR)));
            show(message);
        });
    }

    @Override
    public void onClear(String by) {
        mc.execute(() -> show(info("Chat history was cleared by " + by + ".")));
    }

    @Override
    public void onAnnounce(JsonObject payload) {
        // Parse off the client thread; a payload this client cannot read is dropped quietly.
        net.iqaddons.mod.runs.RecordAnnounce.Announce announce = net.iqaddons.mod.runs.RecordAnnounce.parse(payload);
        if (announce == null) return;
        if (!net.iqaddons.mod.runs.WrSettings.recordAlert(announce.category())) return;
        mc.execute(() -> {
            try {
                net.iqaddons.mod.runs.RunRecorder.learnTabListColors();
                Component line = net.iqaddons.mod.runs.RecordAnnounce.line(payload,
                        net.iqaddons.mod.runs.RunsFormat.Live.INSTANCE, java.time.ZoneId.systemDefault());
                if (line == null) return;
                show(line);
                if (net.iqaddons.mod.runs.WrSettings.soundAlert(announce.category())) {
                    // New record: the advancement "challenge complete" fanfare; matched: a short level-up ding.
                    mc.getSoundManager().play(announce.tied()
                            ? SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.0f)
                            : SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f));
                }
            } catch (RuntimeException e) {
                log.warn("Could not show a record announcement", e);
            }
        });
    }

    @Override
    public void onDisconnected(int code, String reason, boolean wasReady, long retryMillis) {
        mc.execute(() -> {
            String retry = formatSeconds(retryMillis);
            if (code == IqChatConnection.CLOSE_BANNED) {
                show(error(reason.isEmpty() ? "You are banned from IQ Chat." : reason));
                outageShown = true;
            } else if (code == IqChatConnection.CLOSE_AUTH_FAILED) {
                if (!authFailureShown) show(error("Could not verify your Minecraft session for IQ Chat. Retrying in " + retry + "."));
                authFailureShown = true;
            } else if (code == IqChatConnection.CLOSE_LICENSE_REQUIRED) {
                if (!outageShown) show(error(NO_LICENSE_TEXT));
                outageShown = true;
                toggled = false;
            } else if (code == IqChatConnection.CLOSE_TOO_MANY) {
                show(error("Too many IQ Chat connections from this account. Retrying in " + retry + "."));
                outageShown = true;
            } else if (wasReady && !outageShown) {
                show(info("Lost connection to IQ Chat, reconnecting..."));
                outageShown = true;
            }
            if (toggled && code == IqChatConnection.CLOSE_BANNED) toggled = false;
        });
    }

    @Override
    public void onAuthFailure(Exception error) {
        log.warn("IQ Chat Mojang login failed: {}", error.toString());
    }

    // ---- rendering (client thread) -----------------------------------------------------------

    private void showMessage(IqChatConnection.ChatMessage message, boolean live) {
        lastShownTimestamp = Math.max(lastShownTimestamp, message.timestamp());
        if (message.fromDiscord() && !Configuration.iqChatShowDiscord) return;
        if (!message.fromDiscord()) {
            synchronized (recentNames) {
                recentNames.remove(message.name());
                recentNames.add(message.name());
                if (recentNames.size() > MAX_RECENT_NAMES) recentNames.remove(recentNames.iterator().next());
            }
        }
        show(format(message));
        if (live && Configuration.iqChatMentionSound && !ownName.isEmpty()
                && !message.name().equalsIgnoreCase(ownName) && ChatText.mentions(message.text(), ownName)) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.8f));
        }
    }

    /** "[IQ icon] [Discord icon] Name: text", with hover and click-to-reply on the name. */
    public static MutableComponent format(IqChatConnection.ChatMessage message) {
        MutableComponent result = line();
        if (message.fromDiscord()) {
            result.append(Component.literal(DISCORD_GLYPH).withStyle(s -> s.withFont(ICON_FONT).withColor(DISCORD_COLOR)
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Sent from the IQ Discord")))));
            result.append(Component.literal(" "));
        }
        String name = ChatText.sanitize(message.name());
        String hover = (message.fromDiscord() ? "Discord user" : "Minecraft player\nClick to reply")
                + (message.staff() ? "\nIQ Chat staff" : "");
        NickStyles.NickStyle reward = message.fromDiscord() || !net.iqaddons.mod.runs.WrSettings.recordIcons() ? null : NickStyles.current().get(name);
        if (reward != null && reward.icon() != null) {
            result.append(net.iqaddons.mod.render.text.RecordIcons.mark(reward, net.minecraft.network.chat.Style.EMPTY));
        }
        result.append(Component.literal(name).withStyle(s -> s.withColor(message.fromDiscord() ? DISCORD_COLOR : NAME_COLOR)
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover)))
                .withClickEvent(message.fromDiscord() ? null : new ClickEvent.SuggestCommand("/iqc " + name + " "))));
        result.append(Component.literal(": ").withStyle(s -> s.withColor(SEPARATOR_COLOR)));
        result.append(Component.literal(ChatText.sanitize(message.text())).withStyle(s -> s.withColor(TEXT_COLOR)));
        return result;
    }

    /** Start of every IQ Chat line: the IQ cube icon (hover "IQ Chat") and a space. */
    public static MutableComponent line() {
        return Component.empty()
                .append(Component.literal(ICON_GLYPH).withStyle(s -> s.withFont(ICON_FONT).withColor(0xFFFFFF)
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("IQ Chat")))))
                .append(Component.literal(" "));
    }

    private static MutableComponent info(String text) {
        return line().append(Component.literal(text).withStyle(s -> s.withColor(INFO_COLOR)));
    }

    private static MutableComponent error(String text) {
        return line().append(Component.literal(text).withStyle(s -> s.withColor(ERROR_COLOR)));
    }

    private static String formatSeconds(long millis) {
        long seconds = Math.max(1, millis / 1000);
        return seconds >= 120 ? (seconds / 60) + "m" : seconds + "s";
    }

    /** Test hook: also hands every IQ Chat line to {@code sink}; null removes it. */
    public void setSink(Consumer<Component> sink) {
        this.sink = sink;
    }

    private void show(Component component) {
        Consumer<Component> current = sink;
        if (current != null) current.accept(component);
        if (mc.gui != null) mc.gui.hud.getChat().addClientSystemMessage(component);
    }

    /** Test hook: renders a message exactly as if it came from the server. */
    public void receiveForTest(IqChatConnection.ChatMessage message) {
        showMessage(message, true);
    }
}
