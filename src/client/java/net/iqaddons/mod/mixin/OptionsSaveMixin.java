package net.iqaddons.mod.mixin;

import net.iqaddons.mod.IQKeyBindingStore;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors IQ key mappings into {@code iqaddons-keybinds.json} every time vanilla saves options.
 */
@Mixin(Options.class)
public class OptionsSaveMixin {

    @Inject(method = "save", at = @At("TAIL"))
    private void iq$saveKeyBindings(CallbackInfo ci) {
        IQKeyBindingStore.save();
    }
}
