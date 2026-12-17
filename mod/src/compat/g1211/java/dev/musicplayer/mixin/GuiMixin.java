package dev.musicplayer.mixin;

import dev.musicplayer.compat.CanvasImpl;
import dev.musicplayer.hud.HudLayers;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** После ванильного HUD: если загрузчик под F1 не позвал наш слой, рисуем сами (субтитры под F1, кино). */
@Mixin(Gui.class)
public abstract class GuiMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void overtone$afterHud(GuiGraphics graphics, DeltaTracker tick, CallbackInfo ci) {
        HudLayers.afterVanillaHud(() -> new CanvasImpl(graphics));
    }
}
