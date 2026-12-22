package dev.turbolauncher.pocketui.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Рисует кнопку инвентаря вплотную к хотбару. Касание по ней ловит лаунчер и нажимает клавишу инвентаря. */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {
    @Inject(method = "renderHotbar", at = @At("TAIL"))
    private void pocketui$inventoryButton(DrawContext context, RenderTickCounter counter, CallbackInfo info) {
        int x = context.getScaledWindowWidth() / 2 + 91;
        int y = context.getScaledWindowHeight() - 22;
        context.fill(x, y, x + 22, y + 22, 0xB0202428);
        context.drawBorder(x, y, 22, 22, 0xFF8E969B);
        for (int i = 0; i < 3; i++) context.fill(x + 5 + i * 5, y + 10, x + 7 + i * 5, y + 12, 0xFFFFFFFF);
    }
}
