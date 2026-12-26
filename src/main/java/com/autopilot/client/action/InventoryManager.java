package com.autopilot.client.action;

import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** 背包/快捷栏管理：选槽、查找、投掷。 */
public final class InventoryManager {
    private final Minecraft mc;

    public InventoryManager(Minecraft mc) {
        this.mc = mc;
    }

    private Inventory inventory() {
        LocalPlayer p = this.mc.player;
        return p != null ? p.getInventory() : null;
    }

    public void selectSlot(int slot) {
        Inventory inv = this.inventory();
        if (inv != null && slot >= 0 && slot < 9) {
            inv.setSelectedSlot(slot);
        }
    }

    public int selectedSlot() {
        Inventory inv = this.inventory();
        return inv != null ? inv.getSelectedSlot() : 0;
    }

    public int findHotbarSlot(Predicate<ItemStack> predicate) {
        Inventory inv = this.inventory();
        if (inv == null) {
            return -1;
        }
        NonNullList<ItemStack> items = inv.getNonEquipmentItems();
        for (int i = 0; i < 9 && i < items.size(); i++) {
            if (predicate.test(items.get(i))) {
                return i;
            }
        }
        return -1;
    }

    public int findPlaceableSlot() {
        return this.findHotbarSlot(BlockPlacer::isPlaceable);
    }

    /** 查找可食用的食物槽位。 */
    public int findFoodSlot() {
        return this.findHotbarSlot(st -> !st.isEmpty() && st.has(DataComponents.FOOD));
    }

    /** 丢弃指定槽位（-1 表示当前手持）。 */
    public void dropItem(int slot) {
        LocalPlayer p = this.mc.player;
        if (p == null) {
            return;
        }
        if (slot >= 0 && slot < 9) {
            this.selectSlot(slot);
        }
        MultiPlayerGameMode gm = this.mc.gameMode;
        if (gm != null) {
            gm.dropItem(p, true);
        }
    }
}
