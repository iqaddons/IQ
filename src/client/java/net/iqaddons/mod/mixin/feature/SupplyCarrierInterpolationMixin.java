package net.iqaddons.mod.mixin.feature;

import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LinearInterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Giant;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Restores the pre-26.2 client interpolation for Kuudra supply carriers (giants) and the
 * supply interaction zombies.
 * <p>
 * Since 26.2, living entities use {@code SteppedInterpolationHandler}, which buffers server
 * movement and replays it later at an adaptive speed. That makes the held crate trail the server
 * and makes each interaction zombie drift on its own, so the waypoint and hitboxes look laggy
 * and ghosted. Up to 26.1.x every move started a 3-step linear interpolation, which is exactly
 * what {@link LinearInterpolationHandler} still does.
 * <p>
 * Called from the {@link Entity} constructor, so the handler is picked once at spawn.
 */
@Mixin(LivingEntity.class)
public abstract class SupplyCarrierInterpolationMixin {

    @Inject(method = "createInterpolationHandler", at = @At("HEAD"), cancellable = true)
    private void iq$legacySupplyInterpolation(CallbackInfoReturnable<InterpolationHandler> cir) {
        Object self = this;
        if (!(self instanceof Giant) && !(self instanceof Zombie)) return;
        if (!PhaseOneConfig.supplyWaypoints || !KuudraStateManager.get().isInKuudra()) return;

        cir.setReturnValue(LinearInterpolationHandler.create((Entity) self));
    }
}
