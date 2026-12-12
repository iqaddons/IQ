package net.iqaddons.mod.mixin;

import net.iqaddons.mod.hud.HudManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public class ScreenForegroundMixin {

    @Inject(
            method = "extractRenderStateWithTooltipAndSubtitles",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;extractDeferredElements(IIF)V"
            )
    )
    private void iq$renderScreenForegroundWidgets(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
        // Do not test "(Object) this instanceof AbstractContainerScreen" here: ProGuard sees the
        // mixin class type, decides the check is always false and strips the whole handler.
        if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?>)) return;

        HudManager hudManager = HudManager.getIfInitialized();
        if (hudManager != null) {
            hudManager.renderScreenForeground(graphics, mouseX, mouseY, a);
        }
    }
}
