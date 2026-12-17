package dev.musicplayer.mixin;

import dev.musicplayer.compat.CanvasImpl;
import dev.musicplayer.hud.HudLayers;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * После ванильного HUD: если загрузчик под F1 не позвал наш слой, рисуем сами (субтитры под F1, кино).
 * В 26.1 HUD рисует Gui, с 26.2 — отдельный Hud: у кого из них нет такого метода, тот пропускается.
 */
@Pseudo
@Mixin(targets = {"net.minecraft.client.gui.Gui", "net.minecraft.client.gui.Hud"})
public abstract class GuiMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At("TAIL"), require = 0)
    private void overtone$afterHud(GuiGraphicsExtractor graphics, DeltaTracker tick, CallbackInfo ci) {
        HudLayers.afterVanillaHud(() -> new CanvasImpl(graphics));
    }
}
