package me.ddggdd135.slimeae.core.slimefun.terminals;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class TerminalTransferTest {
    @Test
    void idleSlotSkipsOnlyMissingOrAirInputs() {
        assertFalse(METerminal.hasItem(null));
        assertFalse(METerminal.hasItem(new ItemStack(Material.AIR)));
        assertTrue(METerminal.hasItem(new PaperStack(1, 7)));
    }

    // 用 tag 模拟仅元数据不同的两叠纸，无需在单元测试里启动 Bukkit。
    private static final class PaperStack extends ItemStack {
        private final int tag;

        PaperStack(int amount, int tag) {
            super(Material.PAPER, amount);
            this.tag = tag;
        }

        @Override public boolean isSimilar(ItemStack other) {
            return other instanceof PaperStack paper && tag == paper.tag;
        }

        @Override public boolean equals(Object other) {
            return other instanceof PaperStack stack && isSimilar(stack) && getAmount() == stack.getAmount();
        }

        @Override public int hashCode() { return tag; }
    }

    @Test
    void cursorRequiresExactMetadataAndSpace() {
        ItemStack cursor = new PaperStack(63, 1);
        assertFalse(TerminalTransfer.canMerge(cursor, new PaperStack(1, 2)));
        assertFalse(TerminalTransfer.canMerge(cursor, new PaperStack(2, 1)));
        assertTrue(TerminalTransfer.canMerge(cursor, new PaperStack(1, 1)));
        assertEquals(64, TerminalTransfer.merged(cursor, new PaperStack(1, 1)).getAmount());
        assertEquals(63, cursor.getAmount());
    }

    @Test
    void capacityCountsOnlyUsableStorageAndCombinesPartialStacks() {
        ItemStack[] slots = new ItemStack[36];
        Arrays.fill(slots, new PaperStack(64, 1));
        ItemStack result = new PaperStack(4, 1);
        assertFalse(TerminalTransfer.fits(slots, 64, result));
        slots[0] = new PaperStack(62, 1);
        slots[1] = new PaperStack(62, 2);
        assertFalse(TerminalTransfer.fits(slots, 64, result));
        slots[1] = new PaperStack(62, 1);
        assertTrue(TerminalTransfer.fits(slots, 64, result));
        slots[1] = null;
        assertTrue(TerminalTransfer.fits(slots, 64, result));
    }

    @Test
    void partialDeliveryRollsBackAndDoesNotMutateRecipeResult() {
        ItemStack[] slots = {new PaperStack(60, 1)};
        Inventory inventory = (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(), new Class<?>[] {Inventory.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getStorageContents" -> slots.clone();
                        case "getMaxStackSize" -> 64;
                        case "addItem" -> {
                            slots[0].setAmount(62);
                            ItemStack incoming = ((ItemStack[]) args[0])[0];
                            incoming.setAmount(2);
                            HashMap<Integer, ItemStack> remaining = new HashMap<>();
                            remaining.put(0, incoming);
                            yield remaining;
                        }
                        case "setStorageContents" -> {
                            slots[0] = ((ItemStack[]) args[0])[0];
                            yield null;
                        }
                        default -> throw new AssertionError(method);
                    };
                });
        ItemStack result = new PaperStack(4, 1);
        assertFalse(TerminalTransfer.tryInsert(inventory, result));
        assertEquals(60, slots[0].getAmount());
        assertEquals(4, result.getAmount());
    }

    @Test
    void cacheSeparatesViewersPinContentAndRecipeRevision() {
        UUID id = UUID.randomUUID();
        var original = new METerminal.ViewerState(id, List.of(new PaperStack(1, 1)));
        assertNotEquals(original, new METerminal.ViewerState(id, List.of(new PaperStack(1, 2))));
        assertNotEquals(original, new METerminal.ViewerState(UUID.randomUUID(), original.pinned()));
        assertNotEquals(new METerminal.PageKey("1", 1, "", 0, original),
                new METerminal.PageKey("1", 2, "", 0, original));
    }
}
