package net.iqaddons.mod.manager;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;
import net.iqaddons.mod.render.text.NickStyles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps {@link NickStyles} in sync with the nick list on the IQ server and the Kuudra record
 * rewards (nick colors + record icons of the current record holders).
 *
 * Both lists are polled every 5 minutes with If-None-Match, so an unchanged list costs an empty 304.
 * The last good copy of each is cached on disk and installed at startup, before the first request.
 * What is installed is always {@code NickStyles.merge(nicks, rewards)}: a reward wins over the
 * manual list for the same name.
 */
@Slf4j
public final class NickColorManager {
    // Static fields initialize in order: the URIs must exist before INSTANCE builds its Sources.
    private static final URI NICKS_URI = URI.create("https://license.kuudra.net/api/v1/nicks");
    private static final URI REWARDS_URI = net.iqaddons.mod.runs.RunsText.BASE.resolve("rewards");
    private static final long POLL_MINUTES = 5;
    private static final int MAX_BODY_CHARS = 512 * 1024;
    private static final long MANUAL_COOLDOWN_MILLIS = 10_000L;

    public static final NickColorManager INSTANCE = new NickColorManager();

    /** Where each list is fetched from (tests: both must be set). */
    public static java.util.List<URI> sourceUris() {
        return java.util.Arrays.asList(INSTANCE.nicks.uri, INSTANCE.rewards.uri);
    }

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private ScheduledExecutorService scheduler;
    private final Source nicks = new Source("nick colors", NICKS_URI, "nicks-cache.json", Duration.ofSeconds(10));
    private final Source rewards = new Source("record rewards", REWARDS_URI, "rewards-cache.json", Duration.ofSeconds(5));
    private long lastManualRefresh;

    private NickColorManager() {}

    /** One polled list: its own ETag, last good table and cache file. Only touched on the scheduler thread. */
    private static final class Source {
        final String label;
        final URI uri;
        final String cacheName;
        final Duration timeout;
        volatile String etag;
        /** The list matching {@link #etag}; kept so a 304 can reinstall it. */
        volatile NickStyles.Table table;
        volatile boolean lastFetchFailed;

        Source(String label, URI uri, String cacheName, Duration timeout) {
            this.label = label;
            this.uri = uri;
            this.cacheName = cacheName;
            this.timeout = timeout;
        }
    }

    public synchronized void start() {
        if (scheduler != null) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "iq-nick-colors");
            t.setDaemon(true);
            return t;
        });
        scheduler.execute(this::loadCaches);
        scheduler.scheduleWithFixedDelay(this::fetch, 0, POLL_MINUTES, TimeUnit.MINUTES);
    }

    public synchronized void shutdown() {
        if (scheduler != null) scheduler.shutdownNow();
        scheduler = null;
    }

    private void loadCaches() {
        loadCache(nicks);
        loadCache(rewards);
        installMerged();
    }

    private void loadCache(Source source) {
        try {
            Path file = cacheFile(source.cacheName);
            if (!Files.exists(file)) return;
            String json = Files.readString(file, StandardCharsets.UTF_8);
            source.table = NickStyles.parse(json);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (root.has("etag")) source.etag = root.get("etag").getAsString();
        } catch (Exception e) {
            log.warn("Ignoring unreadable {} cache", source.label, e);
        }
    }

    /** Installs the manual list (or the built-in defaults before it is known) overlaid with the rewards. */
    private void installMerged() {
        NickStyles.Table base = nicks.table != null ? nicks.table : NickStyles.defaults();
        NickStyles.install(NickStyles.merge(base, rewards.table));
    }

    /** Outcome of a manual refresh, for chat feedback. */
    public record RefreshResult(Status status, int nicks, long retryInMillis) {
        public enum Status { UPDATED, UNCHANGED, FAILED, COOLDOWN }
    }

    /**
     * Fetches the lists now instead of waiting for the next poll. Limited to one call every
     * {@value #MANUAL_COOLDOWN_MILLIS} ms so the command cannot be spammed at the server.
     */
    public synchronized CompletableFuture<RefreshResult> refreshNow() {
        long now = System.currentTimeMillis();
        long wait = lastManualRefresh + MANUAL_COOLDOWN_MILLIS - now;
        if (wait > 0) return CompletableFuture.completedFuture(new RefreshResult(RefreshResult.Status.COOLDOWN, NickStyles.current().size(), wait));
        if (scheduler == null) return CompletableFuture.completedFuture(new RefreshResult(RefreshResult.Status.FAILED, NickStyles.current().size(), 0));
        lastManualRefresh = now;
        return CompletableFuture.supplyAsync(this::fetch, scheduler);
    }

    /** Polls both lists, installs the merge and reports on the manual nick list (the rewards are best-effort). */
    private RefreshResult fetch() {
        RefreshResult.Status status = fetch(nicks);
        fetch(rewards);
        if (Thread.currentThread().isInterrupted()) return new RefreshResult(RefreshResult.Status.FAILED, NickStyles.current().size(), 0);
        installMerged();
        return new RefreshResult(status, NickStyles.current().size(), 0);
    }

    private RefreshResult.Status fetch(Source source) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(source.uri)
                    .timeout(source.timeout)
                    .header("Accept", "application/json")
                    .GET();
            String knownTag = source.etag;
            if (knownTag != null) request.header("If-None-Match", knownTag);
            HttpResponse<String> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            if (response.statusCode() == 304) {
                source.lastFetchFailed = false;
                return RefreshResult.Status.UNCHANGED;
            }
            if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
            String body = response.body();
            if (body.length() > MAX_BODY_CHARS) throw new IllegalStateException("response too large");

            NickStyles.Table table = NickStyles.parse(body);
            source.table = table;
            String newTag = response.headers().firstValue("ETag").orElse(null);
            source.etag = newTag;
            saveCache(source, body, newTag);
            source.lastFetchFailed = false;
            log.info("Loaded {} {}", table.size(), source.label);
            return RefreshResult.Status.UPDATED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Keep whatever is known (cache or built-in defaults); log once per outage.
            if (!source.lastFetchFailed) log.warn("Could not refresh {}: {}", source.label, e.toString());
            source.lastFetchFailed = true;
        }
        return RefreshResult.Status.FAILED;
    }

    private void saveCache(Source source, String body, String tag) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            if (tag != null) root.addProperty("etag", tag);
            Path file = cacheFile(source.cacheName);
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            log.warn("Could not save {} cache", source.label, e);
        }
    }

    private static Path cacheFile(String name) {
        return FabricLoader.getInstance().getConfigDir().resolve("iq").resolve(name);
    }
}
