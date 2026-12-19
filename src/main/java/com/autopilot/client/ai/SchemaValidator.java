package com.autopilot.client.ai;

import com.autopilot.AutopilotConfig;
import com.autopilot.client.core.AutopilotContext;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 结构化输出校验：对 LLM 返回的坐标/槽位/时长做合法性校验（越界、空气方块、超距），
 * 非法参数收集为错误列表，反馈回 LLM 自动重试。
 */
public final class SchemaValidator {
    public List<String> validate(List<AiAction> actions, AutopilotContext ctx) {
        List<String> errors = new ArrayList<>();
        if (actions == null || actions.isEmpty()) {
            return errors;
        }
        AutopilotConfig cfg = ctx.config;
        ClientLevel lvl = ctx.level();
        if (lvl == null || ctx.player() == null) {
            errors.add("世界或玩家为空");
            return errors;
        }
        BlockPos playerPos = ctx.player().blockPosition();

        for (AiAction a : actions) {
            switch (a.name()) {
                case "moveTo" -> {
                    double x = a.num("x", Double.NaN);
                    double y = a.num("y", Double.NaN);
                    double z = a.num("z", Double.NaN);
                    if (!isFinite(x) || !isFinite(y) || !isFinite(z)) {
                        errors.add("moveTo 坐标非有限值");
                    } else {
                        double d = dist(playerPos, x, y, z);
                        if (d > cfg.safetyMaxActionDistance) {
                            errors.add("moveTo 超距 (" + (int) d + " > " + (int) cfg.safetyMaxActionDistance + ")");
                        }
                    }
                }
                case "mineBlock", "placeBlock", "useItemOn", "interactBlock" -> {
                    int x = a.int_("x", Integer.MIN_VALUE);
                    int y = a.int_("y", Integer.MIN_VALUE);
                    int z = a.int_("z", Integer.MIN_VALUE);
                    if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
                        errors.add(a.name() + " 缺少坐标");
                        continue;
                    }
                    if (y < cfg.safetyMinSafeY - 10 || y > 320) {
                        errors.add(a.name() + " Y 越界: " + y);
                    }
                    BlockPos bp = new BlockPos(x, y, z);
                    if (Math.sqrt(bp.distSqr(playerPos)) > cfg.safetyMaxActionDistance) {
                        errors.add(a.name() + " 超距");
                    }
                    if ("mineBlock".equals(a.name())) {
                        BlockState st = lvl.getBlockState(bp);
                        if (st.isAir()) {
                            errors.add("mineBlock 目标是空气: " + bp.toShortString());
                        }
                    }
                }
                case "selectSlot" -> {
                    int slot = a.int_("slot", -1);
                    if (slot < 0 || slot > 8) {
                        errors.add("selectSlot 槽位越界: " + slot);
                    }
                }
                case "wait", "jump" -> {
                    int ticks = a.int_("ticks", -1);
                    if (ticks < 0 || ticks > 600) {
                        errors.add(a.name() + " ticks 非法: " + ticks);
                    }
                }
                default -> {
                    // 未知动作由 ActionExecutor 记录警告
                }
            }
        }
        return errors;
    }

    private static boolean isFinite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    private static double dist(BlockPos p, double x, double y, double z) {
        double dx = (double) p.getX() + 0.5 - x;
        double dy = (double) p.getY() + 0.5 - y;
        double dz = (double) p.getZ() + 0.5 - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
