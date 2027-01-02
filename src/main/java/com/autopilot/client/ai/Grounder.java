package com.autopilot.client.ai;

import com.autopilot.client.core.AutopilotContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 候选生成器（Grounder）：模组扫描世界，枚举可达动作候选（挖哪 / 去哪 / 打谁），
 * 每个候选带 id + 真实坐标 + 真实类型 + 距离。
 *
 * <p>LLM 只从菜单里选 id（输出空间锁死为 {@code {"pick":[id,...]}}），坐标与动作由模组回填，
 * 从源头杜绝「编坐标 / 发明动作」的幻觉。</p>
 */
public final class Grounder {
    public record Candidate(int id, String action, String label, Map<String, Object> args) {
    }

    private static final int RADIUS = 24;
    private static final int MAX_PER_TYPE = 2;

    public List<Candidate> generate(AutopilotContext ctx) {
        List<Candidate> out = new ArrayList<>();
        LocalPlayer p = ctx.player();
        ClientLevel lvl = ctx.level();
        if (p == null || lvl == null) {
            return out;
        }
        BlockPos center = p.blockPosition();
        int[] id = {1};

        // 1) 挖资源方块：树 / 矿 / 石 / 食物（每类最近 1~2 个）
        addMineCandidates(out, ctx, center, id, "wood", "木头", Grounder::isWood);
        addMineCandidates(out, ctx, center, id, "ore", "矿石", Grounder::isOre);
        addMineCandidates(out, ctx, center, id, "stone", "石头", Grounder::isStone);
        addMineCandidates(out, ctx, center, id, "food", "食物", Grounder::isCrop);

        // 2) 攻击最近敌对
        LivingEntity hostile = ctx.combat.findNearestHostile(lvl, p, 16.0);
        if (hostile != null) {
            double dist = round(p.distanceTo(hostile));
            out.add(new Candidate(id[0]++, "attackNearest",
                    "攻击 " + hostile.getName().getString() + " 距离" + dist, Map.of()));
        }

        // 3) 喂食最近动物
        Animal animal = animalNear(ctx, p, lvl);
        if (animal != null) {
            double dist = round(p.distanceTo(animal));
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("target", animal.getName().getString());
            args.put("radius", 8.0);
            out.add(new Candidate(id[0]++, "useItemOnEntity",
                    "喂食 " + animal.getName().getString() + " 距离" + dist, args));
        }

        // 4) 进食（有食物）
        if (ctx.inventory.findFoodSlot() >= 0) {
            out.add(new Candidate(id[0]++, "useItem", "进食（手持食物）", Map.of()));
        }

        // 5) 打开背包
        out.add(new Candidate(id[0]++, "openInventory", "打开背包", Map.of()));

        // 6) 探索（随机方向走一段）
        double ang = Math.random() * Math.PI * 2;
        int ex = center.getX() + (int) Math.round(Math.cos(ang) * 12);
        int ez = center.getZ() + (int) Math.round(Math.sin(ang) * 12);
        Map<String, Object> exploreArgs = new LinkedHashMap<>();
        exploreArgs.put("x", (double) ex);
        exploreArgs.put("y", (double) center.getY());
        exploreArgs.put("z", (double) ez);
        out.add(new Candidate(id[0]++, "moveTo", "探索：去 (" + ex + "," + center.getY() + "," + ez + ")", exploreArgs));

        return out;
    }

    /** 把候选列表渲染成紧凑菜单文本（喂给 LLM）。 */
    public static String toMenu(List<Candidate> candidates) {
        StringBuilder sb = new StringBuilder();
        for (Candidate c : candidates) {
            sb.append('#').append(c.id()).append(' ').append(c.label()).append('\n');
        }
        return sb.toString();
    }

    /** 按 LLM 选择的 id 回填成真实动作（坐标由候选表回填，杜绝幻觉）。 */
    public static List<AiAction> resolve(List<Candidate> candidates, List<Integer> picks) {
        List<AiAction> out = new ArrayList<>();
        for (int pid : picks) {
            for (Candidate c : candidates) {
                if (c.id() == pid) {
                    out.add(new AiAction(c.action(), c.args()));
                    break;
                }
            }
        }
        return out;
    }

    private void addMineCandidates(List<Candidate> out, AutopilotContext ctx, BlockPos center, int[] id,
                                   String expectType, String typeLabel, Predicate<BlockState> matcher) {
        List<BlockPos> blocks = ctx.scanner.scanBlocks(center, RADIUS, matcher);
        blocks.sort(Comparator.comparingDouble(b -> b.distSqr(center)));
        int count = 0;
        for (BlockPos bp : blocks) {
            if (count >= MAX_PER_TYPE) {
                break;
            }
            double dist = round(Math.sqrt(bp.distSqr(center)));
            String blockName = ctx.level().getBlockState(bp).getBlock().getName().getString();
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("x", bp.getX());
            args.put("y", bp.getY());
            args.put("z", bp.getZ());
            args.put("expectType", expectType);
            out.add(new Candidate(id[0]++, "mineBlock",
                    "挖" + blockName + " @" + bp.toShortString() + " 距离" + dist, args));
            count++;
        }
    }

    private static Animal animalNear(AutopilotContext ctx, LocalPlayer p, ClientLevel lvl) {
        Entity e = ctx.combat.findNearest(lvl, p, 8.0, en -> en instanceof Animal);
        return e instanceof Animal a ? a : null;
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static boolean isWood(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        return n.contains("log") || n.contains("_wood");
    }

    private static boolean isOre(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        return n.contains("ore") || n.contains("coal");
    }

    private static boolean isStone(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        return n.contains("stone") || n.contains("cobblestone") || n.contains("deepslate");
    }

    private static boolean isCrop(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        return n.contains("wheat") || n.contains("carrot") || n.contains("potato")
                || n.contains("beetroot") || n.contains("melon") || n.contains("pumpkin");
    }
}
