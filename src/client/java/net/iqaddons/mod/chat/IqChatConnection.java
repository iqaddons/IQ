package net.iqaddons.mod.chat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * One IQ Chat WebSocket session with automatic login and reconnects. Pure Java (no Minecraft
 * classes) so it can be tested on a plain JVM.
 *
 * Every state change runs on one daemon thread ("iq-chat"); the Mojang join call also runs
 * there, never on the render thread. Listener callbacks are invoked on that thread too, so a
 * Minecraft listener must hop to the client thread before touching the game.
 */
public final class IqChatConnection {
    public enum State { STOPPED, CONNECTING, AUTHENTICATING, READY, WAITING }

    /** Produces the login frame for a server challenge, e.g. after calling Mojang's join. */
    @FunctionalInterface
    public interface Authenticator {
        JsonObject login(String challenge) throws Exception;

        /** The IQ Supporter license proof sent with a resume; null when there is none. */
        default JsonObject license() { return null; }
    }

    public record ChatMessage(String source, String uuid, String name, String text, long timestamp, boolean staff) {
        public boolean fromDiscord() { return "discord".equals(source); }
    }

    public record OnlinePlayer(String name, boolean staff) {}

    public record Welcome(String uuid, String name, boolean staff, int online, List<ChatMessage> history) {}

    public interface Listener {
        default void onWelcome(Welcome welcome) {}
        default void onMessage(ChatMessage message) {}
        default void onSystem(String text) {}
        default void onError(String code, String text, long retryMillis) {}
        default void onOnline(List<OnlinePlayer> players, int total) {}
        default void onClear(String by) {}
        /** A run record announcement from iq-runs: the frame is the AnnouncePayload plus {@code t}. */
        default void onAnnounce(JsonObject payload) {}
        /** The socket closed (or failed); a reconnect is scheduled in {@code retryMillis}. */
        default void onDisconnected(int code, String reason, boolean wasReady, long retryMillis) {}
        default void onAuthFailure(Exception error) {}
    }

    /** Close codes sent by the server (see vps/iq-chat/src/protocol.ts). */
    public static final int CLOSE_AUTH_FAILED = 4001;
    public static final int CLOSE_AUTH_UNAVAILABLE = 4002;
    public static final int CLOSE_BANNED = 4003;
    public static final int CLOSE_AUTH_TIMEOUT = 4004;
    public static final int CLOSE_LICENSE_REQUIRED = 4005;
    public static final int CLOSE_TOO_MANY = 4008;
    private static final int CLOSE_LOCAL_FAILURE = 1006;

    private static final long SILENCE_LIMIT_MILLIS = 75_000L;
    private static final long WATCHDOG_PERIOD_MILLIS = 15_000L;
    private static final long STABLE_MILLIS = 60_000L;
    private static final long BANNED_RETRY_MILLIS = 30 * 60_000L;
    private static final long REJECTED_RETRY_MILLIS = 5 * 60_000L;
    private static final int MAX_FRAME_CHARS = 256 * 1024;

    private final URI uri;
    private final Authenticator authenticator;
    private final Listener listener;
    private final String userAgent;
    private final LongSupplier clock;
    private final HttpClient http;
    private final ScheduledExecutorService executor;
    private final ReconnectBackoff backoff = new ReconnectBackoff(() -> ThreadLocalRandom.current().nextDouble());

    // Everything below is only touched on the executor thread, except `state` (read anywhere).
    private volatile State state = State.STOPPED;
    private boolean running;
    private int generation;
    private WebSocket socket;
    private CompletableFuture<WebSocket> sendChain;
    private String challenge;
    private String resumeToken;
    private long lastFrameAt;
    private long readySince;
    private ScheduledFuture<?> watchdog;
    private ScheduledFuture<?> reconnectTask;
    private volatile long nextAttemptAt;

    public IqChatConnection(URI uri, Authenticator authenticator, Listener listener, String userAgent) {
        this(uri, authenticator, listener, userAgent, System::currentTimeMillis);
    }

    IqChatConnection(URI uri, Authenticator authenticator, Listener listener, String userAgent, LongSupplier clock) {
        this.uri = uri;
        this.authenticator = authenticator;
        this.listener = listener;
        this.userAgent = userAgent;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "iq-chat");
            thread.setDaemon(true);
            return thread;
        });
    }

    public State state() { return state; }
    public boolean isReady() { return state == State.READY; }
    public boolean isRunning() { return state != State.STOPPED; }

    /** Milliseconds until the next reconnect attempt while waiting, else 0. */
    public long retryInMillis() {
        return state == State.WAITING ? Math.max(0, nextAttemptAt - clock.getAsLong()) : 0;
    }

    public void start() {
        executor.execute(() -> {
            if (running) return;
            running = true;
            backoff.reset();
            connect();
        });
    }

    /** Closes the session and stops reconnecting. */
    public void stop() {
        executor.execute(() -> {
            running = false;
            generation++;
            cancelTimers();
            WebSocket ws = socket;
            socket = null;
            if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").whenComplete((ignored, error) -> ws.abort());
            state = State.STOPPED;
        });
    }

    /** Stops and releases the thread; the instance cannot be restarted. */
    public void shutdown() {
        stop();
        executor.shutdown();
    }

    /** Reconnects now if a retry is pending, skipping the remaining wait. */
    public void reconnectNow() {
        executor.execute(() -> {
            if (!running) return;
            backoff.reset();
            if (state == State.WAITING) {
                cancelTimers();
                connect();
            }
        });
    }

    public boolean say(String text) {
        JsonObject frame = new JsonObject();
        frame.addProperty("t", "say");
        frame.addProperty("text", text);
        return sendWhenReady(frame);
    }

    public boolean requestOnline() {
        JsonObject frame = new JsonObject();
        frame.addProperty("t", "online");
        return sendWhenReady(frame);
    }

    public boolean moderate(String action, String target, String duration, String reason) {
        JsonObject frame = new JsonObject();
        frame.addProperty("t", "mod");
        frame.addProperty("action", action);
        if (target != null) frame.addProperty("target", target);
        if (duration != null) frame.addProperty("duration", duration);
        if (reason != null) frame.addProperty("reason", reason);
        return sendWhenReady(frame);
    }

    private boolean sendWhenReady(JsonObject frame) {
        if (state != State.READY) return false;
        String json = frame.toString();
        executor.execute(() -> {
            if (state == State.READY) send(json);
        });
        return true;
    }

    // ---- connection lifecycle (executor thread) ---------------------------------------------

    private void connect() {
        if (!running) return;
        int attempt = ++generation;
        state = State.CONNECTING;
        challenge = null;
        lastFrameAt = clock.getAsLong();
        startWatchdog();
        http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .header("User-Agent", userAgent)
                .buildAsync(uri, new SocketListener(attempt))
                .whenComplete((ws, error) -> executor.execute(() -> {
                    if (attempt != generation) {
                        if (ws != null) ws.abort();
                        return;
                    }
                    if (error != null) closed(attempt, CLOSE_LOCAL_FAILURE, rootMessage(error));
                }));
    }

    private void opened(int attempt, WebSocket ws) {
        if (attempt != generation) {
            ws.abort();
            return;
        }
        socket = ws;
        sendChain = CompletableFuture.completedFuture(ws);
        state = State.AUTHENTICATING;
        lastFrameAt = clock.getAsLong();
    }

    private void send(String json) {
        WebSocket ws = socket;
        if (ws == null) return;
        // java.net.http.WebSocket allows one outstanding send at a time: chain them.
        sendChain = sendChain
                .exceptionally(error -> ws)
                .thenCompose(ignored -> ws.sendText(json, true));
    }

    private void closed(int attempt, int code, String reason) {
        if (attempt != generation) return;
        generation++;
        boolean wasReady = state == State.READY;
        cancelTimers();
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.abort();
        if (!running) {
            state = State.STOPPED;
            return;
        }
        long now = clock.getAsLong();
        if (wasReady && now - readySince >= STABLE_MILLIS) backoff.reset();
        long delay = switch (code) {
            case CLOSE_BANNED, CLOSE_LICENSE_REQUIRED -> backoff.jitter(BANNED_RETRY_MILLIS);
            case CLOSE_AUTH_FAILED, CLOSE_TOO_MANY -> backoff.atLeast(REJECTED_RETRY_MILLIS);
            case WebSocket.NORMAL_CLOSURE, 1001 -> backoff.atLeast(3_000L); // server restart: come back soon, spread out
            default -> backoff.next();
        };
        if (code == CLOSE_AUTH_FAILED) resumeToken = null;
        state = State.WAITING;
        nextAttemptAt = now + delay;
        reconnectTask = executor.schedule(this::connect, delay, TimeUnit.MILLISECONDS);
        safely(() -> listener.onDisconnected(code, reason, wasReady, delay));
    }

    private void startWatchdog() {
        if (watchdog != null) watchdog.cancel(false);
        int attempt = generation;
        watchdog = executor.scheduleWithFixedDelay(() -> {
            if (attempt == generation && clock.getAsLong() - lastFrameAt > SILENCE_LIMIT_MILLIS) {
                closed(attempt, CLOSE_LOCAL_FAILURE, "connection timed out");
            }
        }, WATCHDOG_PERIOD_MILLIS, WATCHDOG_PERIOD_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void cancelTimers() {
        if (watchdog != null) watchdog.cancel(false);
        if (reconnectTask != null) reconnectTask.cancel(false);
        watchdog = null;
        reconnectTask = null;
    }

    // ---- frames (executor thread) ------------------------------------------------------------

    private void frame(int attempt, String json) {
        if (attempt != generation) return;
        lastFrameAt = clock.getAsLong();
        JsonObject frame;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) return;
            frame = parsed.getAsJsonObject();
        } catch (RuntimeException malformed) {
            return;
        }
        switch (string(frame, "t")) {
            case "challenge" -> onChallenge(attempt, string(frame, "serverId"));
            case "welcome" -> onWelcome(frame);
            case "msg" -> {
                ChatMessage message = message(frame);
                if (message != null) safely(() -> listener.onMessage(message));
            }
            case "sys" -> safely(() -> listener.onSystem(ChatText.sanitize(string(frame, "text"))));
            case "err" -> {
                String code = string(frame, "code");
                if ("RESUME_FAILED".equals(code)) {
                    resumeToken = null;
                    if (challenge != null) authenticate(attempt, challenge);
                    return;
                }
                long retry = frame.has("retryMs") ? frame.get("retryMs").getAsLong() : 0;
                safely(() -> listener.onError(code, ChatText.sanitize(string(frame, "text")), retry));
            }
            case "online" -> {
                List<OnlinePlayer> players = new ArrayList<>();
                if (frame.has("players") && frame.get("players").isJsonArray()) {
                    for (JsonElement element : frame.getAsJsonArray("players")) {
                        if (!element.isJsonObject()) continue;
                        String name = string(element.getAsJsonObject(), "name");
                        if (ChatText.isNick(name)) players.add(new OnlinePlayer(name, bool(element.getAsJsonObject(), "staff")));
                    }
                }
                int total = frame.has("total") ? frame.get("total").getAsInt() : players.size();
                safely(() -> listener.onOnline(players, total));
            }
            case "clear" -> safely(() -> listener.onClear(ChatText.sanitize(string(frame, "by"))));
            case "announce" -> safely(() -> listener.onAnnounce(frame));
            default -> { }
        }
    }

    private void onChallenge(int attempt, String serverChallenge) {
        if (state != State.AUTHENTICATING || serverChallenge.isEmpty() || serverChallenge.length() > 128) return;
        challenge = serverChallenge;
        if (resumeToken != null) {
            JsonObject resume = new JsonObject();
            resume.addProperty("t", "resume");
            resume.addProperty("token", resumeToken);
            JsonObject license = authenticator.license();
            if (license != null) resume.add("license", license);
            send(resume.toString());
        } else {
            authenticate(attempt, serverChallenge);
        }
    }

    private void authenticate(int attempt, String serverChallenge) {
        JsonObject login;
        try {
            login = authenticator.login(serverChallenge);
        } catch (Exception e) {
            safely(() -> listener.onAuthFailure(e));
            closed(attempt, CLOSE_AUTH_FAILED, "Minecraft session login failed: " + rootMessage(e));
            return;
        }
        if (attempt == generation) send(login.toString());
    }

    private void onWelcome(JsonObject frame) {
        if (state != State.AUTHENTICATING) return;
        if (frame.has("token") && frame.get("token").isJsonPrimitive()) resumeToken = frame.get("token").getAsString();
        List<ChatMessage> history = new ArrayList<>();
        if (frame.has("history") && frame.get("history").isJsonArray()) {
            JsonArray array = frame.getAsJsonArray("history");
            for (JsonElement element : array) {
                if (!element.isJsonObject()) continue;
                ChatMessage message = message(element.getAsJsonObject());
                if (message != null) history.add(message);
            }
        }
        state = State.READY;
        readySince = clock.getAsLong();
        Welcome welcome = new Welcome(string(frame, "uuid"), string(frame, "name"), bool(frame, "staff"),
                frame.has("online") ? frame.get("online").getAsInt() : 0, List.copyOf(history));
        safely(() -> listener.onWelcome(welcome));
    }

    private static ChatMessage message(JsonObject frame) {
        String name = ChatText.sanitize(string(frame, "name"));
        String text = ChatText.sanitize(string(frame, "text"));
        if (name.isEmpty() || text.isEmpty()) return null;
        String source = "discord".equals(string(frame, "src")) ? "discord" : "game";
        String uuid = frame.has("uuid") && frame.get("uuid").isJsonPrimitive() ? frame.get("uuid").getAsString() : null;
        long ts = frame.has("ts") ? frame.get("ts").getAsLong() : 0L;
        return new ChatMessage(source, uuid, name.length() > 32 ? name.substring(0, 32) : name,
                text.length() > ChatText.MAX_LENGTH ? text.substring(0, ChatText.MAX_LENGTH) : text, ts, bool(frame, "staff"));
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static boolean bool(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() && element.getAsBoolean();
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
    }

    private static void safely(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(IqChatConnection.class).warn("IQ Chat listener failed", e);
        }
    }

    /** Collects text fragments and hands whole frames to the executor. */
    private final class SocketListener implements WebSocket.Listener {
        private final int attempt;
        private final StringBuilder buffer = new StringBuilder();
        private boolean oversized;

        private SocketListener(int attempt) {
            this.attempt = attempt;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            executor.execute(() -> opened(attempt, webSocket));
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (!oversized) {
                buffer.append(data);
                if (buffer.length() > MAX_FRAME_CHARS) {
                    oversized = true;
                    buffer.setLength(0);
                }
            }
            if (last) {
                if (!oversized) {
                    String json = buffer.toString();
                    executor.execute(() -> frame(attempt, json));
                }
                buffer.setLength(0);
                oversized = false;
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
            // The JDK answers pings with a pong by itself; this only feeds the silence watchdog.
            executor.execute(() -> { if (attempt == generation) lastFrameAt = clock.getAsLong(); });
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            executor.execute(() -> closed(attempt, statusCode, reason));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            executor.execute(() -> closed(attempt, CLOSE_LOCAL_FAILURE, rootMessage(error)));
        }
    }
}
