package com.autopilot.client.brain;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.core.AutopilotSession;
import com.autopilot.client.task.AttackNearestTask;
import com.autopilot.client.task.MineBlockTask;
import com.autopilot.client.task.MoveToTask;
import com.autopilot.client.task.PlaceBlockTask;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * 离线脚本智能体（形态 B，真正的「内置 AI」）：
 * 在没有 LLM 时，用「完整 FSM + 目标栈」驱动玩家完成采集 / 建造 / 生存 / 探索，
 * 形成不联网的完整闭环。
 *
 * 目标栈优先级：生存 > 采集（木/石/食物）> 建造（火把防刷怪）> 探索。
 * 生存反射（进食/撤退/战斗）由 BrainController 处理，本类负责更高层的目标规划。
 */
public final class OfflineAgent {
    public enum Phase { IDLE, GATHER_WOOD, GATHER_STONE, GATHER_FOOD, PLACE_TORCH, HIDE, EXPLORE }

    private static final int PHASE_TIMEOUT_TICKS = 300; // 单阶段超时（15 秒）
    private static final int GATHER_RADIUS = 24;

    private final AutopilotContext ctx;
    private final AutopilotSession session;
    private final AutopilotConfig config;
    private Phase phase = Phase.IDLE;
    private int phaseTicks;
    private BlockPos phaseTarget;
    private long lastDecisionAt;

    public OfflineAgent(AutopilotContext ctx, AutopilotSession session) {
        this.ctx = ctx;
        this.session = session;
        this.config = ctx.config;
    }

    public void reset() {
        this.phase = Phase.IDLE;
        this.phaseTicks = 0;
        this.phaseTarget = null;
    }

    public Phase phase() {
        return this.phase;
    }

    /** 每 tick：FSM 驱动，队列忙时等待并防卡死。 */
    public void tick() {
        LocalPlayer p = this.ctx.player();
        if (p == null || this.ctx.level() == null) {
            return;
        }

        // 队列忙 → 等待；超时清空防卡死
        if (this.session.queue().current() != null || this.session.queue().pendingCount() > 0) {
            this.phaseTicks++;
            if (this.phaseTicks > PHASE_TIMEOUT_TICKS * 2) {
                this.session.queue().clear();
                this.phaseTicks = 0;
            }
            return;
        }

        if (System.currentTimeMillis() - this.lastDecisionAt < 500) {
            return;
        }

        this.phaseTicks++;
        switch (this.phase) {
            case IDLE -> evaluate(p);
            case GATHER_WOOD -> gather(p, this::isWood, "木头", Phase.GATHER_STONE);
            case GATHER_STONE -> gather(p, this::isStone, "石头", Phase.GATHER_FOOD);
            case GATHER_FOOD -> gather(p, this::isCrop, "食物", Phase.EXPLORE);
            case PLACE_TORCH -> placeTorch(p);
            case HIDE -> hide(p);
            case EXPLORE -> explore(p);
        }
        this.lastDecisionAt = System.currentTimeMillis();
    }

    /** 目标栈评估：根据态势决定下一阶段。 */
    private void evaluate(LocalPlayer p) {
        this.phaseTicks = 0;
        boolean night = Math.floorMod(this.ctx.level().getLevelData().getGameTime(), 24000L) >= 13000L;

        if (night) {
            if (this.hasTorch()) {
                this.phase = Phase.PLACE_TORCH;
            } else {
                this.phase = Phase.HIDE;
            }
            return;
        }

        // 白天：采集优先级 木 > 石 > 食物 > 探索
        if (this.ctx.inventory.findHotbarSlot(st -> !st.isEmpty() && isWoodLike(st.getHoverName().getString())) < 0) {
            this.phase = Phase.GATHER_WOOD;
        } else if (this.ctx.inventory.findHotbarSlot(st -> !st.isEmpty() && isStoneLike(st.getHoverName().getString())) < 0) {
            this.phase = Phase.GATHER_STONE;
        } else if (p.getFoodData().getFoodLevel() <= 14 && this.ctx.inventory.findFoodSlot() < 0) {
            this.phase = Phase.GATHER_FOOD;
        } else {
            this.phase = Phase.EXPLORE;
        }
    }

    private void gather(LocalPlayer p, Predicate<BlockState> matcher, String label, Phase next) {
        if (this.phaseTarget == null || this.ctx.level().getBlockState(this.phaseTarget).isAir()) {
            Optional<BlockPos> found = this.ctx.scanner.nearestBlock(p.blockPosition(), GATHER_RADIUS, matcher);
            if (found.isEmpty()) {
                // 没找到 → 探索别处
                this.phase = next;
                this.phaseTicks = 0;
                this.phaseTarget = null;
                return;
            }
            this.phaseTarget = found.get();
        }
        BlockPos target = this.phaseTarget;
        // 安全检查
        if (!this.ctx.safety.isSafeToBreak(this.ctx.level(), target)) {
            this.ctx.learning.onHazard(target);
            this.phaseTarget = null;
            this.phase = next;
            return;
        }
        this.session.submit(new MineBlockTask(target));
        AutopilotMod.LOGGER.info("[AutoPilot] 离线采集 {}：{}", label, target.toShortString());
        // 阶段完成判定在 IDLE 重新评估
        this.phase = Phase.IDLE;
    }

    private void placeTorch(LocalPlayer p) {
        int slot = this.ctx.inventory.findHotbarSlot(st -> !st.isEmpty() && isTorch(st.getHoverName().getString()));
        if (slot < 0) {
            this.phase = Phase.HIDE;
            return;
        }
        this.ctx.inventory.selectSlot(slot);
        BlockPos at = p.blockPosition();
        this.session.submit(new PlaceBlockTask(at));
        this.phase = Phase.IDLE;
    }

    private void hide(LocalPlayer p) {
        // 夜晚无火把：躲到最近已知安全处；无则原地等待天亮
        this.session.submit(new com.autopilot.client.task.WaitTask(200));
        this.phase = Phase.IDLE;
        this.phaseTicks = 0;
    }

    private void explore(LocalPlayer p) {
        // 朝随机方向走一段，避开已知危险区块
        Vec3 pos = p.position();
        for (int i = 0; i < 6; i++) {
            double ang = Math.random() * Math.PI * 2;
            Vec3 dest = pos.add(Math.cos(ang) * 16.0, 0.0, Math.sin(ang) * 16.0);
            BlockPos dp = BlockPos.containing(dest.x, dest.y, dest.z);
            if (this.ctx.learning != null && this.ctx.learning.isKnownHazardChunk(dp)) {
                continue;
            }
            this.session.submit(new MoveToTask(new Vec3(dest.x, pos.y, dest.z)));
            this.phase = Phase.IDLE;
            return;
        }
        this.phase = Phase.IDLE;
    }

    private boolean hasTorch() {
        return this.ctx.inventory.findHotbarSlot(st -> !st.isEmpty() && isTorch(st.getHoverName().getString())) >= 0;
    }

    private boolean isWood(BlockState s) {
        return isWoodLike(s.getBlock().getName().getString());
    }

    private boolean isStone(BlockState s) {
        return isStoneLike(s.getBlock().getName().getString());
    }

    private boolean isCrop(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        return n.contains("wheat") || n.contains("carrot") || n.contains("potato")
                || n.contains("beetroot") || n.contains("melon") || n.contains("pumpkin");
    }

    private static boolean isWoodLike(String n) {
        String s = n.toLowerCase();
        return s.contains("log") || s.contains("wood") || s.contains("planks");
    }

    private static boolean isStoneLike(String n) {
        String s = n.toLowerCase();
        return s.contains("stone") || s.contains("cobblestone") || s.contains("coal");
    }

    private static boolean isTorch(String n) {
        return n.toLowerCase().contains("torch") || n.toLowerCase().contains("火把");
    }
}
