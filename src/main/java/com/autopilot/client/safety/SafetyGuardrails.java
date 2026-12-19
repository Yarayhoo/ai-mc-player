package com.autopilot.client.safety;

import com.autopilot.AutopilotConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * 安全护栏：对 AI 动作落点做规则约束，防止误判导致跳岩浆 / 坠虚空 / 误拆建筑 / 误伤中立生物。
 * 由计划层与任务层在执行前调用；不安全动作会被拒绝或降级。
 */
public final class SafetyGuardrails {
    private final AutopilotConfig config;
    private final ProtectedBlocks protectedBlocks = new ProtectedBlocks();

    public SafetyGuardrails(AutopilotConfig config) {
        this.config = config;
    }

    public ProtectedBlocks protectedBlocks() {
        return this.protectedBlocks;
    }

    public void reset() {
        this.protectedBlocks.clear();
    }

    /** 判断目标坐标是否安全可达（不落入岩浆/虚空，Y 不低于阈值）。 */
    public boolean isSafeDestination(ClientLevel level, Vec3 target) {
        if (!this.config.safetyEnabled) {
            return true;
        }
        if (level == null || target == null) {
            return false;
        }
        if (this.config.safetyAvoidVoid && target.y < (double) this.config.safetyMinSafeY) {
            return false;
        }
        if (this.config.safetyAvoidLava) {
            BlockPos feet = BlockPos.containing(target.x, target.y, target.z);
            for (int dy = -1; dy <= 0; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (isLava(level.getBlockState(feet.offset(dx, dy, dz)))) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /** 挖掘前检查：是否受保护方块、是否会挖开岩浆。 */
    public boolean isSafeToBreak(ClientLevel level, BlockPos pos) {
        if (!this.config.safetyEnabled) {
            return true;
        }
        if (level == null || pos == null) {
            return false;
        }
        if (this.config.safetyProtectPlayerBlocks) {
            if (this.protectedBlocks.isOwned(pos)) {
                return false;
            }
            if (ProtectedBlocks.isProtectedByDefault(level.getBlockState(pos))) {
                return false;
            }
        }
        if (this.config.safetyAvoidLava) {
            for (BlockPos p : new BlockPos[]{pos.below(), pos.above(), pos.north(), pos.south(), pos.east(), pos.west()}) {
                if (isLava(level.getBlockState(p))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 放置前检查：目标是否受保护位置。 */
    public boolean isSafeToPlace(ClientLevel level, BlockPos pos) {
        if (!this.config.safetyEnabled) {
            return true;
        }
        if (pos == null) {
            return false;
        }
        return !(this.config.safetyProtectPlayerBlocks && this.protectedBlocks.isOwned(pos));
    }

    /** 是否应触发撤退/进食反射（低血量或脚下悬空）。 */
    public boolean shouldFlee(ClientLevel level, Vec3 playerPos, double health) {
        if (!this.config.safetyEnabled) {
            return false;
        }
        if (health > 0 && health < this.config.safetyFleeHealth) {
            return true;
        }
        if (this.config.safetyAvoidVoid && level != null && playerPos != null) {
            BlockPos feet = BlockPos.containing(playerPos.x, playerPos.y, playerPos.z);
            BlockState below = level.getBlockState(feet.below());
            if (below.isAir() && playerPos.y < (double) (this.config.safetyMinSafeY + 20)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLava(BlockState s) {
        return s.is(Blocks.LAVA) || s.is(Blocks.FLOWING_LAVA);
    }
}
