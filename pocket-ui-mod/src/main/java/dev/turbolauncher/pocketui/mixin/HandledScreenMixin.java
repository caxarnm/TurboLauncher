package dev.turbolauncher.pocketui.mixin;

import dev.turbolauncher.pocketui.PocketTouch;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HandledScreen.class)
public abstract class HandledScreenMixin extends Screen {
    @Shadow protected int x;
    @Shadow protected int y;
    @Shadow protected ScreenHandler handler;

    @Unique private PocketTouch pocketui$touch;

    protected HandledScreenMixin(Text title) {
        super(title);
    }

    @Shadow private Slot getSlotAt(double x, double y) {
        throw new AssertionError();
    }

    @Unique private PocketTouch pocketui$touch() {
        if (pocketui$touch == null) pocketui$touch = new PocketTouch((HandledScreen<?>) (Object) this, handler);
        return pocketui$touch;
    }

    @Inject(method = "mouseClicked(DDI)Z", at = @At("HEAD"), cancellable = true)
    private void pocketui$press(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> info) {
        if (pocketui$touch().press(getSlotAt(mouseX, mouseY), mouseX, mouseY, button)) info.setReturnValue(true);
    }

    @Inject(method = "mouseReleased(DDI)Z", at = @At("HEAD"), cancellable = true)
    private void pocketui$release(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> info) {
        if (pocketui$touch().release()) info.setReturnValue(true);
    }

    @Inject(method = "mouseDragged(DDIDD)Z", at = @At("HEAD"), cancellable = true)
    private void pocketui$drag(double mouseX, double mouseY, int button, double dx, double dy, CallbackInfoReturnable<Boolean> info) {
        if (pocketui$touch().isPressed()) info.setReturnValue(true);
    }

    @Inject(method = "drawSlot", at = @At("HEAD"), cancellable = true)
    private void pocketui$hideFlying(DrawContext context, Slot slot, CallbackInfo info) {
        if (pocketui$touch().hides(slot)) info.cancel();
    }

    @Inject(method = "drawMouseoverTooltip", at = @At("HEAD"), cancellable = true)
    private void pocketui$noTooltipOverSlots(DrawContext context, int mouseX, int mouseY, CallbackInfo info) {
        if (pocketui$touch().hasSelection()) info.cancel();
    }

    @Inject(method = "render(Lnet/minecraft/client/gui/DrawContext;IIF)V", at = @At("TAIL"))
    private void pocketui$render(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo info) {
        pocketui$touch().render(context, x, y);
    }
}
