package net.iqaddons.mod.runs;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * HTTP client for the iq-runs service. All work runs on one daemon thread ("IQ-Runs"), never the client thread.
 * The session token is cached until 5 minutes before it expires.
 */
@Slf4j
public final class RunsClient {
    public static RunsClient INSTANCE = new RunsClient();

    public enum SubmitResult { ACCEPTED, REJECTED, FAILED, BLOCKED }

    /** Outcome of a submit; {@code message} is the chat line, non-null only for {@link SubmitResult#BLOCKED}. */
    public record Submit(SubmitResult result, String message) {
        static Submit of(SubmitResult result) {
            return new Submit(result, null);
        }
    }

    private static final long CONFIG_POLL_MINUTES = 10;
    private static final long CONFIG_RETRY_MINUTES = 1;
    private static final long TOKEN_MARGIN_MS = 5 * 60_000L;
    private static final long[] RETRY_DELAYS_SECONDS = {0, 20, 60};

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private final String userAgent = "IQ/" + FabricLoader.getInstance().getModContainer("iqaddons")
            .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");

    /** Submits not finished yet; {@link #shutdown()} fails them so no caller waits forever. */
    private final Set<CompletableFuture<Submit>> pending = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService executor;
    private volatile RunsRemoteConfig config = RunsRemoteConfig.disabled();
    // Only touched on the executor thread.
    private String token;
    private long tokenExpiresAt;
    private volatile boolean admin;
    /** After a failed login the heartbeat waits this long before asking Mojang again. */
    private static final long PRESENCE_MINUTES = 3;
    private static final long PRESENCE_AUTH_RETRY_MS = 30 * 60_000L;
    private long presenceAuthRetryAt;

    private RunsClient() {}

    public synchronized void start() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "IQ-Runs");
            t.setDaemon(true);
            return t;
        });
        scheduleConfigFetch(0);
        executor.scheduleWithFixedDelay(this::presenceBeat, 1, PRESENCE_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * Every few minutes while in a world: tells the runs service this player has IQ open (kept in memory there,
     * read with /iq online). Runs with every IQ feature off; quiet on any failure, the next beat retries.
     */
    private void presenceBeat() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) return;
            long now = System.currentTimeMillis();
            boolean hasToken = token != null && now < tokenExpiresAt - TOKEN_MARGIN_MS;
            if (!hasToken && now < presenceAuthRetryAt) return;
            if (ensureToken() != 200) {
                presenceAuthRetryAt = now + PRESENCE_AUTH_RETRY_MS;
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("version", RunRecorder.modVersion());
            HttpResponse<String> response = send(HttpRequest.newBuilder(RunsText.BASE.resolve("presence"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)));
            if (response.statusCode() == 401) clearToken();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // offline or service down
        }
    }

    /** Admin: who sent a heartbeat in the last minutes. */
    public synchronized CompletableFuture<Reply> online() {
        return authed("GET", "admin/presence", null);
    }

    public synchronized void shutdown() {
        if (executor != null) executor.shutdownNow();
        executor = null;
        for (CompletableFuture<Submit> f : pending) f.complete(Submit.of(SubmitResult.FAILED));
        pending.clear();
    }

    /** {@link RunsRemoteConfig#disabled()} until the first successful fetch. */
    public RunsRemoteConfig config() {
        return config;
    }

    public synchronized CompletableFuture<Submit> submit(JsonObject payload) {
        if (executor == null) return CompletableFuture.completedFuture(Submit.of(SubmitResult.FAILED));
        CompletableFuture<Submit> result = new CompletableFuture<>();
        pending.add(result);
        result.whenComplete((r, e) -> pending.remove(result));
        JsonObject body = payload.deepCopy();
        attempt(body.toString(), 0, result);
        return result;
    }

    private void attempt(String body, int index, CompletableFuture<Submit> result) {
        ScheduledExecutorService ex;
        synchronized (this) { ex = executor; }
        if (ex == null) {
            result.complete(Submit.of(SubmitResult.FAILED));
            return;
        }
        try {
            ex.schedule(() -> {
                Reply reply = submitOnce(body);
                switch (RunsText.verdict(reply.status())) {
                    case ACCEPTED -> result.complete(Submit.of(SubmitResult.ACCEPTED));
                    case REJECTED -> {
                        String blocked = RunsText.blockedMessage(reply.status(), reply.body());
                        result.complete(blocked != null ? new Submit(SubmitResult.BLOCKED, blocked)
                                : Submit.of(SubmitResult.REJECTED));
                    }
                    case RETRY -> {
                        if (index + 1 < RETRY_DELAYS_SECONDS.length) attempt(body, index + 1, result);
                        else result.complete(Submit.of(SubmitResult.FAILED));
                    }
                }
            }, RETRY_DELAYS_SECONDS[index], TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            result.complete(Submit.of(SubmitResult.FAILED)); // executor shut down meanwhile
        }
    }

    /** One submit try (with the single 401 re-auth). Returns the HTTP status and body (status {@link RunsText#NETWORK_ERROR} when none). */
    private Reply submitOnce(String body) {
        try {
            for (int auth = 0; auth < 2; auth++) {
                int status = ensureToken();
                if (status != 200) return new Reply(status, new JsonObject());
                HttpResponse<String> response = send(HttpRequest.newBuilder(RunsText.BASE)
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + token)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)));
                if (RunsText.shouldReauth(response.statusCode(), auth)) {
                    clearToken();
                    continue;
                }
                return new Reply(response.statusCode(), parseObject(response.body()));
            }
            return new Reply(401, new JsonObject()); // unreachable: the second pass always returns; kept so a persistent 401 is never a retry
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Run submit failed: {}", e.toString());
        }
        return new Reply(RunsText.NETWORK_ERROR, new JsonObject());
    }

    /** HTTP status plus parsed JSON body (empty object when the body is not a JSON object). */
    public record Reply(int status, JsonObject body) {}

    /** Result of {@code /iq runs ping}; {@code admin} is null when the login did not complete. */
    public record Ping(boolean up, long latencyMs, RunsRemoteConfig config, List<String> allowedModVersions,
                       Boolean admin, String error) {}

    /** True once a login told the mod this account is an admin; cleared with the token. */
    public boolean isAdmin() {
        return admin;
    }

    /** Account uuid of the last admin login on this PC (config/iq/runs-admin.txt), or "" when none; loaded on first use. */
    private volatile String adminHint;

    /**
     * Whether to show the admin commands (/iq runs ping, sim, view): this session logged in as an admin, or this
     * account did on an earlier launch. Only hides commands; the server still checks every admin call.
     */
    public boolean showAdminCommands() {
        if (admin) return true;
        String hint = adminHint;
        if (hint == null) adminHint = hint = readAdminHint();
        return !hint.isEmpty() && hint.equals(currentUuid());
    }

    private static java.nio.file.Path adminHintFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("iq").resolve("runs-admin.txt");
    }

    private static String readAdminHint() {
        try {
            java.nio.file.Path file = adminHintFile();
            return java.nio.file.Files.exists(file) ? java.nio.file.Files.readString(file).trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static String currentUuid() {
        java.util.UUID id = Minecraft.getInstance().getUser().getProfileId();
        return id == null ? "" : id.toString();
    }

    /** Remembers (or forgets) this account as an admin after a login. */
    private void rememberAdmin(String uuid, boolean isAdmin) {
        String hint = adminHint == null ? readAdminHint() : adminHint;
        String next = isAdmin ? uuid : hint.equals(uuid) ? "" : hint;
        adminHint = next;
        if (next.equals(hint)) return;
        try {
            java.nio.file.Path file = adminHintFile();
            java.nio.file.Files.createDirectories(file.getParent());
            if (next.isEmpty()) java.nio.file.Files.deleteIfExists(file);
            else java.nio.file.Files.writeString(file, next);
        } catch (Exception e) {
            log.warn("Could not save the IQ runs admin hint: {}", e.toString());
        }
    }

    public synchronized CompletableFuture<Ping> ping() {
        CompletableFuture<Ping> result = new CompletableFuture<>();
        enqueue(() -> result.complete(doPing()), () -> result.complete(
                new Ping(false, 0L, RunsRemoteConfig.disabled(), List.of(), null, "client not started")));
        return result;
    }

    /** POST sim: admin-only simulated run. One attempt. */
    public synchronized CompletableFuture<Reply> simulate(JsonObject payload, boolean verified) {
        JsonObject body = new JsonObject();
        JsonObject copy = payload.deepCopy();
        body.add("payload", copy);
        body.addProperty("verified", verified);
        return authed("POST", "sim", body.toString());
    }

    public synchronized CompletableFuture<Reply> runDetail(long id) {
        return authed("GET", "admin/run/" + id, null);
    }

    /**
     * GET leaderboard. Sends the bearer only when one is cached (or an admin session needs a quiet refresh);
     * never forces a login for regular players. One attempt.
     */
    public synchronized CompletableFuture<Reply> leaderboard(String period) {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(leaderboardOnce(period)),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** GET records (current holder of each category); same bearer rule and single attempt as {@link #leaderboard}. */
    public synchronized CompletableFuture<Reply> records() {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(publicGetOnce("records")),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** GET completions (most completed Infernal runs of a period); same bearer rule and single attempt as {@link #leaderboard}. */
    public synchronized CompletableFuture<Reply> completions(String period) {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(publicGetOnce("completions?period=" + java.net.URLEncoder.encode(period, StandardCharsets.UTF_8)
                        + "&limit=" + LeaderboardView.MAX_ROWS)),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** GET stats (all-time player stats ranking, first page); same bearer rule and single attempt as {@link #leaderboard}. */
    public synchronized CompletableFuture<Reply> stats(String stat) {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(publicGetOnce("stats?stat=" + java.net.URLEncoder.encode(stat, StandardCharsets.UTF_8)
                        + "&limit=" + LeaderboardView.MAX_ROWS)),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** GET player: Power Ranking profile of a uuid (404 when it has no runs or points). Single attempt. */
    public synchronized CompletableFuture<Reply> player(String uuid) {
        return publicGet("player?uuid=" + java.net.URLEncoder.encode(uuid, StandardCharsets.UTF_8));
    }

    /** GET players: name search (2-16 of A-Z, 0-9, _). Single attempt. */
    public synchronized CompletableFuture<Reply> searchPlayers(String query) {
        return publicGet("players?q=" + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8));
    }

    /** GET me/reward: the record categories this account holds, its choice and the style shown. Forces a login. */
    public synchronized CompletableFuture<Reply> rewardState() {
        return authed("GET", "me/reward", null);
    }

    /** POST me/reward: shows this held category's style ({@code null}: the highest held). Forces a login. */
    public synchronized CompletableFuture<Reply> chooseReward(String category) {
        JsonObject body = new JsonObject();
        if (category == null) body.add("category", com.google.gson.JsonNull.INSTANCE); else body.addProperty("category", category);
        return authed("POST", "me/reward", body.toString());
    }

    private CompletableFuture<Reply> publicGet(String path) {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(publicGetOnce(path)),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** GET results: the latest closed Daily, Weekly and Monthly with both top 10s. Single attempt. */
    public synchronized CompletableFuture<Reply> results() {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(publicGetOnce("results")),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /**
     * POST completions: +1 completed Infernal for this account.
     * A network error or 5xx is tried again once, 30 s later; anything else is final. Never throws.
     */
    public synchronized CompletableFuture<Reply> completion(String modVersion) {
        JsonObject body = new JsonObject();
        body.addProperty("modVersion", modVersion);
        String json = body.toString();
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> {
            Reply first = callOnce("POST", "completions", json);
            if (RunsText.verdict(first.status()) != RunsText.Verdict.RETRY) {
                result.complete(first);
                return;
            }
            ScheduledExecutorService ex;
            synchronized (this) { ex = executor; }
            try {
                if (ex == null) throw new IllegalStateException("stopped");
                ex.schedule(() -> result.complete(callOnce("POST", "completions", json)), 30, TimeUnit.SECONDS);
            } catch (RuntimeException e) {
                result.complete(first);
            }
        }, () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    private Reply leaderboardOnce(String period) {
        return publicGetOnce("leaderboard?period=" + java.net.URLEncoder.encode(period, StandardCharsets.UTF_8)
                + "&limit=" + LeaderboardView.MAX_ROWS
                + "&unique=" + (WrSettings.bestRunPerParty() ? "1" : "0"));
    }

    private Reply publicGetOnce(String path) {
        try {
            boolean useToken = token != null && System.currentTimeMillis() < tokenExpiresAt - TOKEN_MARGIN_MS;
            if (!useToken && admin) useToken = ensureToken() == 200;
            HttpRequest.Builder b = HttpRequest.newBuilder(RunsText.BASE.resolve(path))
                    .timeout(Duration.ofSeconds(15)).GET();
            if (useToken) b.header("Authorization", "Bearer " + token);
            HttpResponse<String> response = send(b);
            if (useToken && response.statusCode() == 401) clearToken();
            return new Reply(response.statusCode(), parseObject(response.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Runs GET {} failed: {}", path, e.toString());
        }
        return new Reply(RunsText.NETWORK_ERROR, new JsonObject());
    }

    /**
     * POST link: binds the Discord account that asked for {@code code} (Discord /link) to this
     * Minecraft account. Forces a login like {@link #ping()}; one attempt.
     */
    public synchronized CompletableFuture<Reply> link(String code) {
        JsonObject body = new JsonObject();
        body.addProperty("code", code);
        return authed("POST", "link", body.toString());
    }

    public synchronized CompletableFuture<Reply> clearSims() {
        return authed("DELETE", "sim", null);
    }

    private CompletableFuture<Reply> authed(String method, String path, String body) {
        CompletableFuture<Reply> result = new CompletableFuture<>();
        enqueue(() -> result.complete(callOnce(method, path, body)),
                () -> result.complete(new Reply(RunsText.NETWORK_ERROR, new JsonObject())));
        return result;
    }

    /** Runs the task on the IQ-Runs thread; runs {@code onFail} (caller thread) when there is no executor. */
    private void enqueue(Runnable task, Runnable onFail) {
        ScheduledExecutorService ex;
        synchronized (this) { ex = executor; }
        if (ex == null) {
            onFail.run();
            return;
        }
        try {
            ex.execute(task);
        } catch (RuntimeException e) {
            onFail.run();
        }
    }

    private Ping doPing() {
        long started = System.nanoTime();
        long latency;
        RunsRemoteConfig cfg;
        List<String> versions = new ArrayList<>();
        try {
            HttpResponse<String> health = send(HttpRequest.newBuilder(RunsText.BASE.resolve("health"))
                    .timeout(Duration.ofSeconds(10)).GET());
            latency = (System.nanoTime() - started) / 1_000_000L;
            if (health.statusCode() != 200) return new Ping(false, latency, RunsRemoteConfig.disabled(), versions, null,
                    "HTTP " + health.statusCode());
            HttpResponse<String> response = send(HttpRequest.newBuilder(RunsText.BASE.resolve("config"))
                    .timeout(Duration.ofSeconds(10)).GET());
            if (response.statusCode() != 200) return new Ping(true, latency, RunsRemoteConfig.disabled(), versions, null,
                    "config HTTP " + response.statusCode());
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            JsonObject flags = root.has("flags") && root.get("flags").isJsonObject() ? root.getAsJsonObject("flags") : new JsonObject();
            cfg = new RunsRemoteConfig(
                    root.has("clientMaxMs") ? root.get("clientMaxMs").getAsLong() : 0L,
                    flag(flags, "submitEnabled"), flag(flags, "showSubmitToast"),
                    flag(flags, "leaderboardEnabled"), flag(flags, "rewardsEnabled"), longOf(root, "officialMaxMs"),
                    longOf(root, "statsMaxMs"));
            if (root.has("allowedModVersions") && root.get("allowedModVersions").isJsonArray()) {
                for (JsonElement e : root.getAsJsonArray("allowedModVersions")) versions.add(e.getAsString());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Ping(false, 0L, RunsRemoteConfig.disabled(), versions, null, "interrupted");
        } catch (Exception e) {
            return new Ping(false, 0L, RunsRemoteConfig.disabled(), versions, null, e.getClass().getSimpleName());
        }
        Boolean adminFlag = null;
        try {
            // A non-admin token is dropped so a changed RUNS_ADMIN_UUIDS is picked up without restarting Minecraft.
            if (!admin) token = null;
            if (ensureToken() == 200) adminFlag = admin;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Runs ping login failed: {}", e.toString());
        }
        return new Ping(true, latency, cfg, versions, adminFlag, null);
    }

    /** One authenticated call with the single 401 re-auth. Never throws. */
    private Reply callOnce(String method, String path, String body) {
        try {
            for (int auth = 0; auth < 2; auth++) {
                int status = ensureToken();
                if (status != 200) return new Reply(status, new JsonObject());
                HttpRequest.Builder b = HttpRequest.newBuilder(RunsText.BASE.resolve(path))
                        .timeout(Duration.ofSeconds(15))
                        .header("Authorization", "Bearer " + token);
                if (body != null) {
                    b.header("Content-Type", "application/json")
                            .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                } else {
                    b.method(method, HttpRequest.BodyPublishers.noBody());
                }
                HttpResponse<String> response = send(b);
                if (RunsText.shouldReauth(response.statusCode(), auth)) {
                    clearToken();
                    continue;
                }
                return new Reply(response.statusCode(), parseObject(response.body()));
            }
            return new Reply(401, new JsonObject());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Runs {} {} failed: {}", method, path, e.toString());
        }
        return new Reply(RunsText.NETWORK_ERROR, new JsonObject());
    }

    private static JsonObject parseObject(String body) {
        try {
            JsonElement e = JsonParser.parseString(body);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }

    private void clearToken() {
        token = null;
        admin = false;
    }

    /** Makes sure a valid token is cached. Returns 200 on success, otherwise the failing HTTP status. */
    private int ensureToken() throws Exception {
        if (token != null && System.currentTimeMillis() < tokenExpiresAt - TOKEN_MARGIN_MS) return 200;
        clearToken();
        HttpResponse<String> challengeResponse = send(HttpRequest.newBuilder(RunsText.BASE.resolve("auth/challenge"))
                .timeout(Duration.ofSeconds(10)).GET());
        if (challengeResponse.statusCode() != 200) return challengeResponse.statusCode();
        String challenge = JsonParser.parseString(challengeResponse.body()).getAsJsonObject().get("challenge").getAsString();

        Minecraft mc = Minecraft.getInstance();
        User user = mc.getUser();
        mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), RunsText.mojangServerId(challenge));

        JsonObject login = new JsonObject();
        login.addProperty("name", user.getName());
        login.addProperty("challenge", challenge);
        HttpResponse<String> session = send(HttpRequest.newBuilder(RunsText.BASE.resolve("auth/session"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(login.toString(), StandardCharsets.UTF_8)));
        if (session.statusCode() != 200) return session.statusCode();
        JsonObject parsed = JsonParser.parseString(session.body()).getAsJsonObject();
        token = parsed.get("token").getAsString();
        tokenExpiresAt = parsed.get("expiresAt").getAsLong();
        admin = parsed.has("admin") && parsed.get("admin").isJsonPrimitive() && parsed.get("admin").getAsBoolean();
        if (user.getProfileId() != null) rememberAdmin(user.getProfileId().toString(), admin);
        return 200;
    }

    private synchronized void scheduleConfigFetch(long delayMinutes) {
        if (executor == null) return;
        try {
            executor.schedule(this::fetchConfig, delayMinutes, TimeUnit.MINUTES);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // shutting down
        }
    }

    private void fetchConfig() {
        boolean ok = false;
        try {
            HttpResponse<String> response = send(HttpRequest.newBuilder(RunsText.BASE.resolve("config"))
                    .timeout(Duration.ofSeconds(10)).GET());
            if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            JsonObject flags = root.has("flags") && root.get("flags").isJsonObject() ? root.getAsJsonObject("flags") : new JsonObject();
            config = new RunsRemoteConfig(
                    root.has("clientMaxMs") ? root.get("clientMaxMs").getAsLong() : 0L,
                    flag(flags, "submitEnabled"),
                    flag(flags, "showSubmitToast"),
                    flag(flags, "leaderboardEnabled"),
                    flag(flags, "rewardsEnabled"),
                    longOf(root, "officialMaxMs"),
                    longOf(root, "statsMaxMs"));
            ok = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            log.warn("Could not fetch runs config: {}", e.toString());
        }
        // A failed fetch (exception or non-200) must not keep stale flags: every flag is false until a fetch succeeds.
        if (!ok) config = RunsRemoteConfig.disabled();
        scheduleConfigFetch(ok ? CONFIG_POLL_MINUTES : CONFIG_RETRY_MINUTES);
    }

    private static long longOf(JsonObject root, String name) {
        JsonElement e = root.get(name);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsLong() : 0L;
    }

    private static boolean flag(JsonObject flags, String name) {
        JsonElement e = flags.get(name);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.header("Accept", "application/json").header("User-Agent", userAgent).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
