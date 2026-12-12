package net.iqaddons.mod.mixin.feature;

import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.iqaddons.mod.utils.EntityDetectorUtil;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Giant;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides the vanilla supply crate (the skull held by the invisible supply giant).
 * <p>
 * The crate follows the giant's body yaw, which vanilla turns toward the movement direction
 * while the supply is pulled and back once it stops, so the model swings away from the real
 * supply position. With this option only the supply waypoint is drawn.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class HideSupplyCrateMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void iq$hideSupplyCrate(
            E entity, Frustum frustum, double camX, double camY, double camZ, float partialTick,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!(entity instanceof Giant giant)) return;
        if (!PhaseOneConfig.supplyWaypoints || !PhaseOneConfig.SupplyWaypointsConfig.hideSupplyCrate) return;
        if (!KuudraStateManager.get().isInKuudra() || !EntityDetectorUtil.isSupplyCarrier(giant)) return;

        cir.setReturnValue(false);
    }
}
