package net.iqaddons.mod.utils;

import lombok.experimental.UtilityClass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Giant;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

@UtilityClass
public class EntityDetectorUtil {

    private static final Minecraft mc = Minecraft.getInstance();

    public static <T extends Entity> @NotNull List<T> getEntitiesOfType(@NotNull Class<T> entityClass) {
        ClientLevel world = mc.level;
        if (world == null) {
            return Collections.emptyList();
        }

        List<T> entities = new ArrayList<>();
        for (Entity entity : world.entitiesForRendering()) {
            if (entityClass.isInstance(entity)) {
                entities.add(entityClass.cast(entity));
            }
        }
        return entities;
    }

    public static <T extends Entity> @NotNull List<T> getEntitiesOfType(
            @NotNull Class<T> entityClass,
            @NotNull Predicate<T> predicate
    ) {
        ClientLevel world = mc.level;
        if (world == null) {
            return Collections.emptyList();
        }

        List<T> entities = new ArrayList<>();
        for (Entity entity : world.entitiesForRendering()) {
            if (!entityClass.isInstance(entity)) continue;

            T typedEntity = entityClass.cast(entity);
            if (predicate.test(typedEntity)) {
                entities.add(typedEntity);
            }
        }
        return entities;
    }

    public static <T extends Entity> @NotNull Optional<T> findEntityOfType(
            @NotNull Class<T> entityClass,
            @NotNull Predicate<T> predicate
    ) {
        ClientLevel world = mc.level;
        if (world == null) {
            return Optional.empty();
        }

        for (Entity entity : world.entitiesForRendering()) {
            if (!entityClass.isInstance(entity)) continue;

            T typedEntity = entityClass.cast(entity);
            if (predicate.test(typedEntity)) {
                return Optional.of(typedEntity);
            }
        }
        return Optional.empty();
    }

    public static @NotNull List<Giant> getSupplyCarriers() {
        return getEntitiesOfType(Giant.class, EntityDetectorUtil::isSupplyCarrier);
    }

    /** A giant that carries a Kuudra supply crate (the crate is the skull in its hand). */
    public static boolean isSupplyCarrier(@NotNull Giant giant) {
        return giant.getY() < 67.0 && isHoldingSkull(giant);
    }

    public static @NotNull List<ArmorStand> getArmorStandsByName(@NotNull String nameContains) {
        return getEntitiesOfType(ArmorStand.class, stand ->
                stand.hasCustomName()
                        && stand.getCustomName() != null
                        && stand.getCustomName().getString().contains(nameContains)
        );
    }

    public static @NotNull List<ArmorStand> getCompletedPileStands() {
        return getArmorStandsByName("SUPPLIES RECEIVED");
    }

    public static @NotNull Optional<ArmorStand> findElle() {
        for (ArmorStand stand : getEntitiesOfType(ArmorStand.class)) {
            if (stand.hasCustomName()
                    && stand.getCustomName() != null
                    && stand.getCustomName().getString().toLowerCase(java.util.Locale.ROOT).contains("elle")) {
                return Optional.of(stand);
            }
        }
        return Optional.empty();
    }

    private static boolean isHoldingSkull(@NotNull Giant giant) {
        ItemStack heldItem = giant.getMainHandItem();
        if (heldItem.isEmpty()) return false;

        return heldItem.is(Items.PLAYER_HEAD) || heldItem.is(Items.SKELETON_SKULL) ||
                heldItem.is(Items.WITHER_SKELETON_SKULL) || heldItem.is(Items.ZOMBIE_HEAD) ||
                heldItem.is(Items.CREEPER_HEAD) || heldItem.is(Items.PIGLIN_HEAD) ||
                heldItem.is(Items.DRAGON_HEAD);
    }

    public static @NotNull List<ArmorStand> getAllArmorStands() {
        return getEntitiesOfType(ArmorStand.class);
    }

    public static Optional<AbstractClientPlayer> findPlayerByName(@NotNull String name) {
        if (mc.level == null) return Optional.empty();

        for (AbstractClientPlayer player : mc.level.players()) {
            if (player.getName().getString().equalsIgnoreCase(name)) {
                return Optional.of(player);
            }
        }

        return Optional.empty();
    }

    public static @Nullable AbstractClientPlayer findPlayerById(int entityId) {
        if (mc.level == null) return null;
        for (AbstractClientPlayer player : mc.level.players()) {
            if (player.getId() == entityId) {
                return player;
            }
        }
        return null;
    }
}


