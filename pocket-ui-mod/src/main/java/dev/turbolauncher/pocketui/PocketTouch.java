package dev.turbolauncher.pocketui;

import dev.turbolauncher.pocketui.mixin.CreativeScreenAccessor;
import dev.turbolauncher.pocketui.mixin.CreativeSlotAccessor;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

/** Состояние касаний одного открытого окна: выделение, двойное нажатие и анимации. */
public final class PocketTouch {
    private static final long MOVE_MS = 200;
    private static final long DOUBLE_TAP_MS = 350;
    private static final long HALF_HOLD_MS = 450;
    private static final int CLOSE_SIZE = 18;

    private record Flight(ItemStack stack, Slot from, Slot to, long start) {}

    private final HandledScreen<?> screen;
    private final ScreenHandler handler;
    private final List<Flight> flights = new ArrayList<>();
    private Slot selected;
    private ItemStack selectedStack = ItemStack.EMPTY;
    private boolean half;
    private boolean pressed;
    private long pressedAt;

    public PocketTouch(HandledScreen<?> screen, ScreenHandler handler) {
        this.screen = screen;
        this.handler = handler;
    }

    /** true — нажатие обработано, обычная логика игры не нужна. */
    public boolean press(Slot slot, double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        if (mouseX >= screen.width - CLOSE_SIZE - 6 && mouseX < screen.width - 6 && mouseY >= 6 && mouseY < 6 + CLOSE_SIZE) {
            screen.close();
            return true;
        }
        if (!handler.getCursorStack().isEmpty()) {
            clear();
            return false;
        }
        if (slot == null) {
            clear();
            return false;
        }
        dropStaleSelection();
        long now = System.currentTimeMillis();
        if (selected == null) {
            select(slot, now);
        } else if (selected == slot) {
            boolean quick = now - pressedAt <= DOUBLE_TAP_MS;
            clear();
            if (quick) act(slot, null, false);
        } else {
            Slot from = selected;
            boolean wasHalf = half;
            clear();
            if (isCatalog(slot)) select(slot, now);
            else act(from, slot, wasHalf);
        }
        pressed = true;
        return true;
    }

    public boolean release() {
        boolean consumed = pressed;
        pressed = false;
        return consumed;
    }

    public boolean isPressed() {
        return pressed;
    }

    public boolean hasSelection() {
        return selected != null;
    }

    /** Пока предмет летит, в конечном слоте он не рисуется. */
    public boolean hides(Slot slot) {
        long now = System.currentTimeMillis();
        for (Flight flight : flights) {
            if (flight.to == slot && now - flight.start < MOVE_MS) return true;
        }
        return false;
    }

    private void select(Slot slot, long now) {
        if (slot.getStack().isEmpty()) return;
        selected = slot;
        selectedStack = slot.getStack().copy();
        half = false;
        pressedAt = now;
    }

    private void clear() {
        selected = null;
        selectedStack = ItemStack.EMPTY;
        half = false;
    }

    /** Смена вкладки, прокрутка каталога или чужое действие могли убрать выбранный предмет. */
    private void dropStaleSelection() {
        if (selected != null
            && (!handler.slots.contains(selected) || !PocketMoves.same(selected.getStack(), selectedStack))) {
            clear();
        }
    }

    private void act(Slot from, Slot to, boolean halfStack) {
        MinecraftClient client = MinecraftClient.getInstance();
        PlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;
        PocketMoves moves = new PocketMoves(player, client.interactionManager);
        ItemStack moving = from.getStack().copy();
        Map<Slot, ItemStack> before = new IdentityHashMap<>();
        for (Slot slot : handler.slots) before.put(slot, slot.getStack().copy());

        if (screen instanceof CreativeInventoryScreen) {
            creative(moves, from, to, halfStack);
        } else if (to == null) {
            moves.doubleTap(handler, from);
        } else {
            moves.move(handler, from, to, halfStack);
        }
        animateChanges(from, to, moving, before);
    }

    private void creative(PocketMoves moves, Slot from, Slot to, boolean halfStack) {
        ItemStack stack = from.getStack();
        if (isCatalog(from)) {
            ItemStack full = stack.copyWithCount(halfStack ? (stack.getMaxCount() + 1) / 2 : stack.getMaxCount());
            if (to == null) moves.creativeToHotbar(full);
            else if (!isTrash(to)) moves.creativePut(full, playerSlotId(to));
        } else if (isTrash(from)) {
            return;
        } else if (to == null) {
            moves.creativeDoubleTap(playerSlotId(from));
        } else if (isTrash(to)) {
            moves.creativeSet(playerSlotId(from), ItemStack.EMPTY);
        } else {
            moves.creativeMove(playerSlotId(from), playerSlotId(to), halfStack);
        }
    }

    private void animateChanges(Slot from, Slot to, ItemStack moving, Map<Slot, ItemStack> before) {
        long now = System.currentTimeMillis();
        for (Slot slot : handler.slots) {
            ItemStack was = before.get(slot);
            ItemStack is = slot.getStack();
            if (was == null || is.isEmpty()) continue;
            boolean sameItem = PocketMoves.same(was, is);
            if (slot == from) {
                // При обмене предметы летят навстречу друг другу.
                if (!sameItem && to != null) flights.add(new Flight(is.copy(), to, from, now));
            } else if (PocketMoves.same(is, moving) && (!sameItem || is.getCount() > was.getCount())) {
                flights.add(new Flight(is.copy(), from, slot, now));
            }
        }
    }

    private boolean isTrash(Slot slot) {
        return screen instanceof CreativeInventoryScreen
            && slot == ((CreativeScreenAccessor) screen).pocketui$deleteItemSlot();
    }

    private boolean isCatalog(Slot slot) {
        if (!(screen instanceof CreativeInventoryScreen) || slot instanceof CreativeSlotAccessor || isTrash(slot)) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        return client.player != null && slot.inventory != client.player.getInventory();
    }

    /** Номер слота в обычном инвентаре игрока. */
    private static int playerSlotId(Slot slot) {
        if (slot instanceof CreativeSlotAccessor wrapped) return wrapped.pocketui$slot().id;
        return PocketMoves.HOTBAR_START + slot.getIndex();
    }

    public void render(DrawContext context, int left, int top) {
        MinecraftClient client = MinecraftClient.getInstance();
        TextRenderer font = client.textRenderer;
        long now = System.currentTimeMillis();
        dropStaleSelection();
        if (selected != null && pressed && !half && now - pressedAt >= HALF_HOLD_MS && selectedStack.getCount() > 1) {
            half = true;
        }

        context.getMatrices().push();
        context.getMatrices().translate(0f, 0f, 300f);
        if (selected != null) {
            int x = left + selected.x;
            int y = top + selected.y;
            // Мягкая пульсация примерно раз в секунду.
            int alpha = 70 + (int) (45 * (1 + Math.sin(now / 160.0)));
            context.drawBorder(x - 2, y - 2, 20, 20, 0x80FFFFFF);
            context.drawBorder(x - 1, y - 1, 18, 18, 0xFFFFFFFF);
            context.fill(x, y, x + 16, y + 16, alpha << 24 | 0xFFFFFF);
            Text name = selectedStack.getName();
            int width = font.getWidth(name) + (half ? 28 : 0);
            int start = (screen.width - width) / 2;
            context.fill(start - 4, 2, start + width + 4, 14, 0xC0101416);
            context.drawText(font, name, start, 4, 0xFFFFFFFF, false);
            if (half) context.drawText(font, "1/2", start + width - 20, 4, 0xFF7FE0CD, false);
        }
        flights.removeIf(flight -> now - flight.start >= MOVE_MS);
        for (Flight flight : flights) {
            float t = (now - flight.start) / (float) MOVE_MS;
            float eased = 1 - (1 - t) * (1 - t);
            int x = left + Math.round(flight.from.x + (flight.to.x - flight.from.x) * eased);
            int y = top + Math.round(flight.from.y + (flight.to.y - flight.from.y) * eased);
            context.drawItem(flight.stack, x, y);
            context.drawItemInSlot(font, flight.stack, x, y);
        }
        drawClose(context);
        context.getMatrices().pop();
    }

    private void drawClose(DrawContext context) {
        int x = screen.width - CLOSE_SIZE - 6;
        context.fill(x, 6, x + CLOSE_SIZE, 6 + CLOSE_SIZE, 0xC0101416);
        context.drawBorder(x, 6, CLOSE_SIZE, CLOSE_SIZE, 0x90FFFFFF);
        for (int i = 0; i < 8; i++) {
            context.fill(x + 5 + i, 11 + i, x + 6 + i, 12 + i, 0xFFFFFFFF);
            context.fill(x + 12 - i, 11 + i, x + 13 - i, 12 + i, 0xFFFFFFFF);
        }
    }
}
