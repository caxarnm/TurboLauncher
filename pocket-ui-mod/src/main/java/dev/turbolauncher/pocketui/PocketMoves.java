package dev.turbolauncher.pocketui;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Перемещение предметов. В выживании используются только обычные клики игры,
 * поэтому сервер проверяет их так же, как клики мышью.
 */
public final class PocketMoves {
    static final int INVENTORY_START = 9;
    static final int HOTBAR_START = 36;
    static final int HOTBAR_END = 45;
    static final int OFFHAND = 45;

    private final PlayerEntity player;
    private final ClientPlayerInteractionManager interactions;

    public PocketMoves(PlayerEntity player, ClientPlayerInteractionManager interactions) {
        this.player = player;
        this.interactions = interactions;
    }

    /** Переносит стопку (или её половину). Занятый другим предметом слот меняется местами с исходным. */
    public boolean move(ScreenHandler handler, Slot from, Slot to, boolean half) {
        ItemStack moving = from.getStack();
        ItemStack target = to.getStack();
        if (from == to || moving.isEmpty() || !from.canTakeItems(player) || !to.canInsert(moving)) return false;
        if (same(moving, target)) {
            if (target.getCount() >= to.getMaxItemCount(target)) return false;
        } else if (!target.isEmpty()) {
            if (half || !from.canInsert(target) || !to.canTakeItems(player)) return false;
        }
        click(handler, from, half && moving.getCount() > 1 ? 1 : 0, SlotActionType.PICKUP);
        click(handler, to, 0, SlotActionType.PICKUP);
        if (!handler.getCursorStack().isEmpty() && from.canInsert(handler.getCursorStack())) {
            click(handler, from, 0, SlotActionType.PICKUP);
        }
        stowCursor(handler);
        return true;
    }

    /** Двойное нажатие. */
    public boolean doubleTap(ScreenHandler handler, Slot slot) {
        if (slot.getStack().isEmpty() || !slot.canTakeItems(player)) return false;
        boolean ownInventory = handler instanceof PlayerScreenHandler
            && slot.id >= INVENTORY_START && slot.id < HOTBAR_END;
        if (!ownInventory) {
            click(handler, slot, 0, SlotActionType.QUICK_MOVE);
            return true;
        }
        int equipment = equipmentSlot(slot.getStack());
        if (equipment >= 0 && move(handler, slot, handler.getSlot(equipment), false)) return true;
        int start = firstPlace(handler, slot.id, slot.getStack());
        return start >= 0 && move(handler, slot, handler.getSlot(start), false);
    }

    /** Слот брони или левой руки для предмета либо -1. */
    int equipmentSlot(ItemStack stack) {
        EquipmentSlot equipment = player.getPreferredEquipmentSlot(stack);
        if ("offhand".equals(equipment.getName())) return OFFHAND;
        return equipment.isArmorSlot() ? 8 - equipment.getEntitySlotId() : -1;
    }

    /** Первое подходящее место с начала инвентаря. Если предмет уже стоит раньше, возвращает -1. */
    int firstPlace(ScreenHandler handler, int fromId, ItemStack stack) {
        for (int id = INVENTORY_START; id < HOTBAR_START; id++) {
            if (id == fromId) return -1;
            Slot slot = handler.getSlot(id);
            ItemStack there = slot.getStack();
            if (there.isEmpty() || same(there, stack) && there.getCount() < slot.getMaxItemCount(there)) return id;
        }
        return -1;
    }

    /** Остаток, который нельзя вернуть (например, из слота крафта), кладётся в инвентарь. */
    private void stowCursor(ScreenHandler handler) {
        for (int pass = 0; pass < 2; pass++) {
            for (Slot slot : handler.slots) {
                ItemStack held = handler.getCursorStack();
                if (held.isEmpty()) return;
                if (slot.inventory != player.getInventory() || !slot.canInsert(held)) continue;
                ItemStack there = slot.getStack();
                boolean fits = pass == 0
                    ? same(there, held) && there.getCount() < slot.getMaxItemCount(there)
                    : there.isEmpty();
                if (fits) click(handler, slot, 0, SlotActionType.PICKUP);
            }
        }
    }

    private void click(ScreenHandler handler, Slot slot, int button, SlotActionType type) {
        interactions.clickSlot(handler.syncId, slot.id, button, type, player);
    }

    // ---- Творческий режим: клиент сам сообщает серверу содержимое слотов ----

    public boolean creativePut(ItemStack stack, int toId) {
        if (stack.isEmpty() || !player.playerScreenHandler.getSlot(toId).canInsert(stack)) return false;
        creativeSet(toId, stack);
        return true;
    }

    public boolean creativeMove(int fromId, int toId, boolean half) {
        Slot from = player.playerScreenHandler.getSlot(fromId);
        Slot to = player.playerScreenHandler.getSlot(toId);
        ItemStack moving = from.getStack().copy();
        ItemStack target = to.getStack().copy();
        if (fromId == toId || moving.isEmpty() || !to.canInsert(moving)) return false;
        boolean merge = same(moving, target);
        if (!merge && !target.isEmpty()) {
            if (half || !from.canInsert(target)) return false;
            if (moving.getCount() > to.getMaxItemCount(moving)) return false;
            creativeSet(toId, moving);
            creativeSet(fromId, target);
            return true;
        }
        int already = merge ? target.getCount() : 0;
        int wanted = half ? (moving.getCount() + 1) / 2 : moving.getCount();
        int moved = Math.min(wanted, to.getMaxItemCount(moving) - already);
        if (moved <= 0) return false;
        creativeSet(toId, moving.copyWithCount(already + moved));
        int left = moving.getCount() - moved;
        creativeSet(fromId, left == 0 ? ItemStack.EMPTY : moving.copyWithCount(left));
        return true;
    }

    /** Кладёт предмет из каталога в хотбар и возвращает номер слота. */
    public int creativeToHotbar(ItemStack stack) {
        int free = -1;
        for (int id = HOTBAR_START; id < HOTBAR_END; id++) {
            ItemStack there = player.playerScreenHandler.getSlot(id).getStack();
            if (same(there, stack)) {
                creativeSet(id, stack);
                return id;
            }
            if (free < 0 && there.isEmpty()) free = id;
        }
        int id = free >= 0 ? free : HOTBAR_START + player.getInventory().selectedSlot;
        creativeSet(id, stack);
        return id;
    }

    /** Двойное нажатие на свой предмет: броня надевается, остальное уходит в начало инвентаря. */
    public int creativeDoubleTap(int fromId) {
        ScreenHandler handler = player.playerScreenHandler;
        ItemStack stack = handler.getSlot(fromId).getStack();
        if (stack.isEmpty()) return -1;
        boolean worn = fromId < INVENTORY_START || fromId == OFFHAND;
        int equipment = worn ? -1 : equipmentSlot(stack);
        if (equipment >= 0 && creativeMove(fromId, equipment, false)) return equipment;
        int start = firstPlace(handler, fromId, stack);
        return start >= 0 && creativeMove(fromId, start, false) ? start : -1;
    }

    public void creativeSet(int id, ItemStack stack) {
        ItemStack copy = stack.copy();
        player.playerScreenHandler.getSlot(id).setStack(copy);
        interactions.clickCreativeStack(copy, id);
    }

    static boolean same(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty() && ItemStack.areItemsAndComponentsEqual(a, b);
    }
}
