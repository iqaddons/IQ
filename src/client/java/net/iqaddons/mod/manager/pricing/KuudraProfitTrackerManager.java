package net.iqaddons.mod.manager.pricing;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.manager.IQPersistentDataStore;
import net.iqaddons.mod.model.profit.chest.data.ChestData;
import net.iqaddons.mod.model.profit.chest.type.ChestType;
import net.iqaddons.mod.model.profit.ProfitData;
import net.iqaddons.mod.model.profit.ProfitScope;
import net.iqaddons.mod.utils.data.DataKey;
import net.iqaddons.mod.utils.MessageUtil;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;

@Slf4j
public final class KuudraProfitTrackerManager {

    private static final long SESSION_WARNING_INTERVAL_MILLIS = 5L * 60L * 1000L;

    private static final DataKey<PersistentKuudraProfit> PROFIT_KEY = DataKey.of("kuudraProfit", PersistentKuudraProfit.class);
    private static final KuudraProfitTrackerManager INSTANCE = new KuudraProfitTrackerManager();

    private final IQPersistentDataStore store = IQPersistentDataStore.get();

    private volatile ProfitData lifetime = new ProfitData();
    private volatile ProfitData session = new ProfitData();
    private volatile ProfitScope currentScope = ProfitScope.SESSION;
    private volatile long lastKuudraActivityAt = 0L;
    private volatile long lastSessionWarningAt = 0L;

    private KuudraProfitTrackerManager() {
        PersistentKuudraProfit persisted = store.getOrDefault(PROFIT_KEY, new PersistentKuudraProfit());
        if (hasData(persisted) || Files.exists(IQPersistentDataStore.DATA_FILE) && store.has(PROFIT_KEY)) {
            lifetime = persisted.lifetime;
            session = persisted.session;
            currentScope = persisted.scope == null
                    ? ProfitScope.SESSION
                    : persisted.scope;
            lastKuudraActivityAt = Math.max(0L, persisted.lastActivityAt);
        }

        if (isSessionExpired()) {
            session = new ProfitData();
            save();
        }
    }

    public static @NotNull KuudraProfitTrackerManager get() {
        return INSTANCE;
    }

    public synchronized void onRunEnd(long runMillis, boolean failed) {
        expireSessionIfNeeded();

        long safeRunMillis = Math.max(0L, runMillis);
        updateRun(lifetime, safeRunMillis, failed);
        updateRun(session, safeRunMillis, failed);
        lastKuudraActivityAt = System.currentTimeMillis();
        lastSessionWarningAt = 0L;

        save();
    }

    public synchronized void onChestBought(ChestData chest) {
        expireSessionIfNeeded();

        updateChest(lifetime, chest);
        updateChest(session, chest);
        lastKuudraActivityAt = System.currentTimeMillis();
        lastSessionWarningAt = 0L;
        save();
    }

    public synchronized void onReroll(boolean shard, long rerollCost) {
        expireSessionIfNeeded();

        updateReroll(lifetime, shard, rerollCost);
        updateReroll(session, shard, rerollCost);
        lastKuudraActivityAt = System.currentTimeMillis();
        lastSessionWarningAt = 0L;
        save();
    }

    /**
     * A High Class Archfiend Helmet roll on a chest that was already counted: a doubled drop
     * adds its value once more, a deleted drop takes it back out.
     */
    public synchronized void onArchfiendRoll(boolean doubled, long value) {
        expireSessionIfNeeded();

        updateArchfiend(lifetime, doubled, value);
        updateArchfiend(session, doubled, value);
        lastKuudraActivityAt = System.currentTimeMillis();
        lastSessionWarningAt = 0L;
        save();
    }

    public synchronized void resetSession() {
        session = new ProfitData();
        lastKuudraActivityAt = 0L;
        lastSessionWarningAt = 0L;
        save();
    }

    public synchronized void resetLifetime() {
        lifetime = new ProfitData();
        save();
    }

    public synchronized void resetAll() {
        lifetime = new ProfitData();
        session = new ProfitData();
        lastKuudraActivityAt = 0L;
        lastSessionWarningAt = 0L;
        save();
    }

    public @NotNull ProfitData lifetime() {
        return lifetime.copy();
    }

    public @NotNull ProfitData session() {
        return session.copy();
    }

    public ProfitData current() {
        return (currentScope == ProfitScope.SESSION) ? session() : lifetime();
    }

    public synchronized void expireSessionIfNeeded() {
        if (lastKuudraActivityAt <= 0L) {
            return;
        }

        long timeSinceActivityMs = System.currentTimeMillis() - lastKuudraActivityAt;

        long sessionTimeoutMillis = sessionTimeoutMillis();

        if (timeSinceActivityMs > sessionTimeoutMillis) {
            session = new ProfitData();
            lastKuudraActivityAt = 0L;
            lastSessionWarningAt = 0L;
            save();
            MessageUtil.sendFormattedMessage("§8[§ePROFIT TRACKER§8] §fSession data has been reset after "
                    + sessionResetMinutes() + " minutes of inactivity.");
            return;
        }

        if (currentScope == ProfitScope.SESSION && timeSinceActivityMs > SESSION_WARNING_INTERVAL_MILLIS) {
            long timeSinceWarningMs = System.currentTimeMillis() - lastSessionWarningAt;
            if (lastSessionWarningAt == 0L || timeSinceWarningMs >= SESSION_WARNING_INTERVAL_MILLIS) {
                lastSessionWarningAt = System.currentTimeMillis();
                long minutesSinceActivity = timeSinceActivityMs / (60 * 1000);
                long minutesUntilReset = (sessionTimeoutMillis - timeSinceActivityMs + 60L * 1000L - 1L) / (60L * 1000L);
                MessageUtil.sendFormattedMessage("§8[§ePROFIT TRACKER§8] §fNo runs in " + minutesSinceActivity + " minutes. Session resets in " + minutesUntilReset + " minutes.");
            }
        }
    }

    public @NotNull ProfitScope scope() {
        return currentScope;
    }

    public synchronized void setScope(@NotNull ProfitScope scope) {
        this.currentScope = scope;
        save();
    }

    public synchronized @NotNull ProfitScope toggleScope() {
        currentScope = (currentScope == ProfitScope.SESSION) ? ProfitScope.LIFETIME : ProfitScope.SESSION;
        save();
        return currentScope;
    }

    private void updateRun(@NotNull ProfitData data, long runMillis, boolean failed) {
        data.runs++;
        if (failed) data.failedRuns++;
        if (runMillis > 0) {
            data.totalRunMillis += runMillis;
            if (!failed && (data.bestRunMillis <= 0 || runMillis < data.bestRunMillis)) {
                data.bestRunMillis = runMillis;
            }
        }
    }

    private void updateChest(@NotNull ProfitData data, @NotNull ChestData record) {
        data.chestsOpened++;
        if (record.type() == ChestType.PAID) {
            data.paidChests++;
        } else {
            data.freeChests++;
        }

        data.grossCoins += record.grossValue();
        data.profit += record.netProfit();
        data.keyCostCoins += record.keyCost();
        data.pricedItems += Math.max(0, record.pricedItems());
        data.essence += Math.max(0, record.essence());
    }

    private void updateReroll(@NotNull ProfitData data, boolean shard, long rerollCost) {
        if (shard) {
            data.shardRerolls++;
        } else {
            data.rerolls++;
        }

        data.rerollCostCoins += Math.max(0L, rerollCost);
        data.profit -= Math.max(0L, rerollCost);
    }

    private void updateArchfiend(@NotNull ProfitData data, boolean doubled, long value) {
        long safeValue = Math.max(0L, value);
        if (doubled) {
            data.archfiendDoubled++;
            data.archfiendGainCoins += safeValue;
            data.grossCoins += safeValue;
            data.profit += safeValue;
        } else {
            data.archfiendDeleted++;
            data.archfiendLossCoins += safeValue;
            data.grossCoins -= safeValue;
            data.profit -= safeValue;
        }
    }

    private boolean hasData(@NotNull PersistentKuudraProfit persisted) {
        return persisted.lifetime.runs > 0 || persisted.session.runs > 0
                || persisted.lifetime.profit != 0 || persisted.session.profit != 0;
    }

    private boolean isSessionExpired() {
        return lastKuudraActivityAt > 0L && (System.currentTimeMillis() - lastKuudraActivityAt) > sessionTimeoutMillis();
    }

    private long sessionTimeoutMillis() {
        return sessionResetMinutes() * 60L * 1000L;
    }

    private int sessionResetMinutes() {
        return Math.max(5, Math.min(120, KuudraGeneralConfig.ProfitTrackerConfig.sessionResetMinutes));
    }

    private synchronized void save() {
        store.set(PROFIT_KEY, new PersistentKuudraProfit(lifetime, session, currentScope, lastKuudraActivityAt));
    }

    @AllArgsConstructor
    private static final class PersistentKuudraProfit {

        public ProfitData lifetime;
        public ProfitData session;
        public ProfitScope scope;
        public long lastActivityAt;

        public PersistentKuudraProfit() {
            this.lifetime = new ProfitData();
            this.session = new ProfitData();
            this.scope = ProfitScope.SESSION;
            this.lastActivityAt = 0L;
        }
    }
}
