package com.autopilot.client.ai;

import com.autopilot.client.core.AutopilotContext;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * 结构化观测（JSON），v0.6.1 起改为「摘要」而非「dump」：详细地形完全留在本地
 * （距离场 / 策略网络直接读，不经过 LLM），只把「脚下地形 + 最近 POI 分类标签」喂给 LLM，大幅省 token。
 */
public final class ObservationBuilder {
    private static final Gson GSON = new Gson();

    public String build(AutopilotContext ctx) {
        return GSON.toJson(buildMap(ctx));
    }

    public Map<String, Object> buildMap(AutopilotContext ctx) {
        LocalPlayer p = ctx.player();
        ClientLevel lvl = ctx.level();
        LinkedHashMap<String, Object> root = new LinkedHashMap<>();
        if (p == null || lvl == null) {
            root.put("error", "无法获取游戏状态（玩家或世界为空）");
            return root;
        }

        Vec3 pos = p.position();
        LinkedHashMap<String, Object> player = new LinkedHashMap<>();
        player.put("x", round(pos.x));
        player.put("y", round(pos.y));
        player.put("z", round(pos.z));
        player.put("dimension", String.valueOf(lvl.dimension()));
        player.put("health", round((double) p.getHealth()));
        player.put("food", p.getFoodData().getFoodLevel());
        player.put("yaw", round((double) p.getYRot()));
        ItemStack held = p.getMainHandItem();
        player.put("held", held.isEmpty() ? "空" : itemName(held));

        Inventory inv = p.getInventory();
        NonNullList<ItemStack> items = inv.getNonEquipmentItems();
        List<String> hotbar = new ArrayList<>();
        for (int i = 0; i < 9 && i < items.size(); i++) {
            ItemStack st = items.get(i);
            hotbar.add(st.isEmpty() ? "空" : itemName(st));
        }
        player.put("hotbar", hotbar);
        root.put("player", player);

        // 摘要式地形：脚下 + 前方地形分类（不再全量 dump 方块名）
        root.put("ground", groundSummary(lvl, p, pos));
        root.put("pois", nearbyPois(lvl, pos, ctx.config.aiObservationRadius, 5));
        root.put("nearbyEntities", nearbyEntities(lvl, pos, 12.0, 6));

        long gameTime = lvl.getLevelData().getGameTime();
        long dayTicks = Math.floorMod(gameTime, 24000L);
        LinkedHashMap<String, Object> time = new LinkedHashMap<>();
        time.put("isNight", dayTicks >= 13000L);
        root.put("time", time);

        return root;
    }

    /** 脚下 + 前方（玩家朝向）地形分类标签。 */
    private String groundSummary(ClientLevel lvl, LocalPlayer p, Vec3 pos) {
        BlockPos feet = BlockPos.containing(pos.x, pos.y, pos.z);
        String below = classify(lvl.getBlockState(feet.below()));
        Vec3 look = p.getLookAngle();
        BlockPos ahead = feet.offset((int) Math.round(look.x), 0, (int) Math.round(look.z));
        String front = classify(lvl.getBlockState(ahead.below()));
        return "脚下=" + below + " 前方=" + front;
    }

    /** 最近 POI 分类标签（树/矿/水/岩浆），同类型只保留最近一个。 */
    private List<Map<String, Object>> nearbyPois(ClientLevel lvl, Vec3 pos, int radius, int cap) {
        BlockPos center = BlockPos.containing(pos.x, pos.y, pos.z);
        Map<String, Map<String, Object>> best = new LinkedHashMap<>();
        for (BlockPos bp : BlockPos.betweenClosed(center.offset(-radius, -radius, -radius), center.offset(radius, radius, radius))) {
            String type = poiType(lvl.getBlockState(bp));
            if (type == null) {
                continue;
            }
            double dist = Math.sqrt(bp.distSqr(center));
            if (dist > radius) {
                continue;
            }
            Map<String, Object> prev = best.get(type);
            if (prev == null || (double) prev.get("dist") > dist) {
                LinkedHashMap<String, Object> e = new LinkedHashMap<>();
                e.put("type", type);
                e.put("dist", round(dist));
                e.put("dir", direction(center, bp));
                best.put(type, e);
            }
        }
        List<Map<String, Object>> list = new ArrayList<>(best.values());
        list.sort(Comparator.comparingDouble(e -> (double) e.get("dist")));
        return list.size() <= cap ? list : list.subList(0, cap);
    }

    private List<Map<String, Object>> nearbyEntities(ClientLevel lvl, Vec3 playerPos, double radius, int cap) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Entity e : lvl.entitiesForRendering()) {
            if (e instanceof LocalPlayer) {
                continue;
            }
            double distSq = e.position().distanceToSqr(playerPos);
            if (distSq > radius * radius) {
                continue;
            }
            LinkedHashMap<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", e.getName().getString());
            entry.put("dist", round(Math.sqrt(distSq)));
            entry.put("hostile", e instanceof Monster);
            if (e instanceof LivingEntity le) {
                entry.put("health", round((double) le.getHealth()));
            }
            entries.add(entry);
        }
        entries.sort(Comparator.comparingDouble(e -> (double) e.get("dist")));
        return entries.size() <= cap ? entries : entries.subList(0, cap);
    }

    /** 地形分类（只输出有意义的标签，其余返回 null 以省 token）。 */
    private static String classify(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        if (n.contains("lava")) {
            return "lava";
        }
        if (n.contains("water")) {
            return "water";
        }
        if (n.contains("log") || n.contains("_wood")) {
            return "tree";
        }
        if (n.contains("leaves")) {
            return "leaves";
        }
        if (n.contains("ore") || n.contains("coal")) {
            return "ore";
        }
        if (n.contains("sand")) {
            return "sand";
        }
        if (n.contains("grass") || n.contains("dirt") || n.contains("mycelium")) {
            return "ground";
        }
        if (n.contains("stone") || n.contains("cobblestone") || n.contains("deepslate")) {
            return "stone";
        }
        if (n.contains("snow") || n.contains("ice")) {
            return "snow";
        }
        return null;
    }

    private static String poiType(BlockState s) {
        String n = s.getBlock().getName().getString().toLowerCase();
        if (n.contains("lava")) {
            return "lava";
        }
        if (n.contains("water")) {
            return "water";
        }
        if (n.contains("log") || n.contains("_wood")) {
            return "tree";
        }
        if (n.contains("ore") || n.contains("coal")) {
            return "ore";
        }
        return null;
    }

    private static String direction(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        String ew = dx > 0 ? "E" : dx < 0 ? "W" : "";
        String ns = dz > 0 ? "S" : dz < 0 ? "N" : "";
        return ns + ew;
    }

    private static String itemName(ItemStack stack) {
        String name = stack.getHoverName().getString();
        return stack.getCount() > 1 ? name + " x" + stack.getCount() : name;
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
