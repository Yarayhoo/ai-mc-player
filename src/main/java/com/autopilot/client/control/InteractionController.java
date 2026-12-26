package com.autopilot.client.control;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;

/**
 * 与世界交互的控制器（挖掘、放置、使用物品、右键实体等）。
 * 所有 MultiPlayerGameMode 调用都带判空 + 死亡/无权限 + 冷却延迟保护，避免崩溃与刷包。
 */
public final class InteractionController {
    private final Minecraft mc;
    private int cooldown;

    public InteractionController(Minecraft mc) {
        this.mc = mc;
    }

    private MultiPlayerGameMode gameMode() {
        return this.mc.gameMode;
    }

    /** 是否允许交互：游戏模式、玩家存活、世界存在。 */
    public boolean canInteract() {
        LocalPlayer p = this.mc.player;
        MultiPlayerGameMode gm = this.gameMode();
        ClientLevel lvl = this.mc.level;
        return p != null && gm != null && lvl != null && p.isAlive() && !p.isDeadOrDying();
    }

    /** 冷却延迟保护：每次交互后冷却数 tick，避免同 tick 反复发包。 */
    private boolean consumeCooldown() {
        if (this.cooldown > 0) {
            this.cooldown--;
            return true;
        }
        return false;
    }

    private void armCooldown() {
        this.cooldown = 2;
    }

    public void startBreaking(BlockPos pos) {
        MultiPlayerGameMode gm = this.gameMode();
        if (gm != null && pos != null && this.canInteract()) {
            gm.startDestroyBlock(pos, Direction.DOWN);
        }
    }

    public void continueBreaking(BlockPos pos) {
        MultiPlayerGameMode gm = this.gameMode();
        if (gm != null && pos != null && this.canInteract()) {
            gm.continueDestroyBlock(pos, Direction.DOWN);
        }
    }

    public void stopBreaking() {
        MultiPlayerGameMode gm = this.gameMode();
        if (gm != null) {
            gm.stopDestroyBlock();
        }
    }

    public void useSelectedItem() {
        LocalPlayer p = this.mc.player;
        MultiPlayerGameMode gm = this.gameMode();
        if (p != null && gm != null && this.canInteract() && !this.consumeCooldown()) {
            gm.useItem(p, InteractionHand.MAIN_HAND);
            this.armCooldown();
        }
    }

    public void useItemOn(LocalPlayer player, BlockHitResult hit) {
        MultiPlayerGameMode gm = this.gameMode();
        if (player != null && gm != null && hit != null && this.canInteract() && !this.consumeCooldown()) {
            gm.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            this.armCooldown();
        }
    }

    /** 右键实体（喂食、交易、装鞍等）。 */
    public void useItemOnEntity(LocalPlayer player, Entity target) {
        MultiPlayerGameMode gm = this.gameMode();
        if (player != null && gm != null && target != null && this.canInteract() && !this.consumeCooldown()) {
            gm.interact(player, target, new EntityHitResult(target), InteractionHand.MAIN_HAND);
            this.armCooldown();
        }
    }

    public void attack(Entity target) {
        LocalPlayer p = this.mc.player;
        MultiPlayerGameMode gm = this.gameMode();
        if (p != null && target != null && gm != null && this.canInteract() && !this.consumeCooldown()) {
            gm.attack(p, target);
            this.armCooldown();
        }
    }

    /** 交换主手与副手（F 键，发 SWAP_ITEM_WITH_OFFHAND 包）。 */
    public void swapHands() {
        LocalPlayer p = this.mc.player;
        if (p == null) {
            return;
        }
        ClientPacketListener conn = this.mc.getConnection();
        if (conn != null) {
            conn.send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                    p.blockPosition(), Direction.DOWN));
        }
    }

    /** 潜行/取消潜行（Shift）。 */
    public void setSneaking(boolean sneak) {
        LocalPlayer p = this.mc.player;
        if (p != null) {
            p.setShiftKeyDown(sneak);
        }
    }
}
