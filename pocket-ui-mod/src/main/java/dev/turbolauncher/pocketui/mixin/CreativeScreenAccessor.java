package dev.turbolauncher.pocketui.mixin;

import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CreativeInventoryScreen.class)
public interface CreativeScreenAccessor {
    @Accessor("deleteItemSlot")
    Slot pocketui$deleteItemSlot();
}
