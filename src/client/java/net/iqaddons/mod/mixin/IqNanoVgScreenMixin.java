package net.iqaddons.mod.mixin;

import net.iqaddons.mod.nanovg.IqNanoVg;
import net.iqaddons.mod.nanovg.IqNanoVgRenderable;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public abstract class IqNanoVgScreenMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void iq$renderNativeNanoVg(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        Screen screen = (Screen) (Object) this;
        if (IqNanoVg.isVulkan() && screen instanceof IqNanoVgRenderable) {
            IqNanoVg.renderNativeScreen(graphics, screen, mouseX, mouseY);
        }
    }
}
