package net.iqaddons.mod.features.kuudra.tracker;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.ScreenClickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraChestOpenEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.features.Feature;
import net.iqaddons.mod.manager.ChestCounterManager;
import net.iqaddons.mod.utils.MessageUtil;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.NotNull;

@Slf4j
public class ChestCounterTrackerFeature extends Feature {

    private static final long OVERLAY_TIMEOUT_MS = 5 * 60 * 1000L;
    public static boolean overlayVisible;

    private final ChestCounterManager manager = ChestCounterManager.get();
    private final CroesusChestSync croesusChestSync = new CroesusChestSync(manager);

    private long lastRunTimestamp;

    public ChestCounterTrackerFeature() {
        super("chestCounterTracker", "Chest Counter Tracker",
                () -> KuudraGeneralConfig.chestCounterTracker
        );
    }

    @Override
    protected void onActivate() {
        subscribe(KuudraRunEndEvent.class, this::onRunEnd);
        subscribe(ClientTickEvent.class, this::onTick);
        subscribe(KuudraChestOpenEvent.class, this::onChestOpen);
        subscribe(ScreenClickEvent.class, event -> croesusChestSync.onClick(event.getScreen()));
        resetState();
    }

    private void onRunEnd(@NotNull KuudraRunEndEvent event) {
        if (!event.isCompleted() && !event.isFailed()) {
            return;
        }

        croesusChestSync.invalidate();
        int current = manager.increment();
        lastRunTimestamp = System.currentTimeMillis();
        overlayVisible = true;

        if (current % 10 == 0 && current < ChestCounterManager.MAX_CHESTS && KuudraGeneralConfig.ChestCounterConfig.chestCounterPartyAnnouncements) {
            MessageUtil.PARTY.sendMessage("[IQ] Completed " + current + " runs, " + (ChestCounterManager.MAX_CHESTS - current) + " left to reach my chest limit.");
            playLevelUp(0.9f);
        }

        if (current == 59 && KuudraGeneralConfig.ChestCounterConfig.chestCounterPartyAnnouncements) {
            MessageUtil.PARTY.sendMessage("[IQ] Run 59/60, dont forget to !dt next run.");
        }

        if (current == ChestCounterManager.MAX_CHESTS) {
            playLevelUp(1.0f);
            MessageUtil.showTitle("§b§l60/60", "§aChest limit reached", 0, 30, 10);
            if (KuudraGeneralConfig.ChestCounterConfig.chestCounterPartyAnnouncements) {
                MessageUtil.PARTY.sendMessage("[IQ] Run 60/60, opening chests :)");
            }

            MessageUtil.sendFormattedMessage("§fYour chest tracker is full! Run §e/iq resetchests §fto reset your percent.");
        }
    }

    private void onChestOpen(@NotNull KuudraChestOpenEvent event) {
        croesusChestSync.invalidate();
        int remaining = manager.decrement();
        MessageUtil.INFO.sendMessage("§fChest tracker: §e" + remaining + "§8/" + ChestCounterManager.MAX_CHESTS);
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (KuudraGeneralConfig.ChestCounterConfig.chestCounterSmartTracking && event.isInGame()) {
            croesusChestSync.onTick(mc.gui.screen(), event.tickCount());
        }

        if (!overlayVisible || !event.isNthTick(10)) {
            return;
        }

        if (KuudraGeneralConfig.ChestCounterConfig.chestCounterVisibility != KuudraGeneralConfig.ChestCounterVisibility.ALWAYS) {
            return;
        }

        if (lastRunTimestamp > 0 && System.currentTimeMillis() - lastRunTimestamp >= OVERLAY_TIMEOUT_MS) {
            overlayVisible = false;
            MessageUtil.sendFormattedMessage("§8[§eChest Tracker§8] §fNo runs completed in the last 5 minutes. §8»§f Overlay hidden.");
        }
    }

    private void resetState() {
        overlayVisible = false;
        lastRunTimestamp = 0L;
    }

    private void playLevelUp(float pitch) {
        if (mc.player == null) return;
        mc.player.playSound(SoundEvents.PLAYER_LEVELUP, 1.0f, pitch);
    }
}