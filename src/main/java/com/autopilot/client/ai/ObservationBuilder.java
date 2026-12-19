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
 * 结构化观测：把游戏状态组织为 JSON（而非纯文本），省 token、便于校验与摘要。
 * 关键数值四舍五入到 0.1，减少冗余。
 */
public final class ObservationBuilder {
    private static final Gson GSON = new Gson();

    /** 结构化观测（JSON 字符串）。 */
    public String build(AutopilotContext ctx) {
        return GSON.toJson(buildMap(ctx));
    }

    /** 结构化观测（Map，供 JSON 或内存使用）。 */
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
        player.put("maxHealth", round((double) p.getMaxHealth()));
        player.put("food", p.getFoodData().getFoodLevel());
        player.put("yaw", round((double) p.getYRot()));
        player.put("pitch", round((double) p.getXRot()));
        ItemStack held = p.getMainHandItem();
        player.put("held", held.isEmpty() ? "空" : itemName(held));

        Inventory inv = p.getInventory();
        NonNullList<ItemStack> items = inv.getNonEquipmentItems();
        int selected = inv.getSelectedSlot();
        List<String> hotbar = new ArrayList<>();
        for (int i = 0; i < 9 && i < items.size(); i++) {
            ItemStack st = items.get(i);
            hotbar.add(st.isEmpty() ? "空" : itemName(st));
        }
        player.put("hotbar", hotbar);
        player.put("selectedSlot", selected);
        root.put("player", player);

        root.put("nearbyBlocks", nearbyBlocks(lvl, pos, ctx.config.aiObservationRadius, 24));
        root.put("nearbyEntities", nearbyEntities(lvl, pos, 12.0, 12));

        long gameTime = lvl.getLevelData().getGameTime();
        long dayTicks = Math.floorMod(gameTime, 24000L);
        LinkedHashMap<String, Object> time = new LinkedHashMap<>();
        time.put("gameTime", gameTime);
        time.put("isNight", dayTicks >= 13000L);
        root.put("time", time);

        return root;
    }

    private List<Map<String, Object>> nearbyBlocks(ClientLevel lvl, Vec3 playerPos, int radius, int cap) {
        BlockPos center = BlockPos.containing(playerPos.x, playerPos.y, playerPos.z);
        BlockPos min = center.offset(-radius, -radius, -radius);
        BlockPos max = center.offset(radius, radius, radius);
        List<Map<String, Object>> entries = new ArrayList<>();

        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = lvl.getBlockState(pos);
            if (!state.isAir()) {
                LinkedHashMap<String, Object> e = new LinkedHashMap<>();
                e.put("x", pos.getX());
                e.put("y", pos.getY());
                e.put("z", pos.getZ());
                e.put("name", state.getBlock().getName().getString());
                e.put("dist", round(Math.sqrt(pos.distSqr(center))));
                entries.add(e);
            }
        }
        entries.sort(Comparator.comparingDouble(e -> (double) e.get("dist")));
        return entries.size() <= cap ? entries : entries.subList(0, cap);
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

    private static String itemName(ItemStack stack) {
        String name = stack.getHoverName().getString();
        return stack.getCount() > 1 ? name + " x" + stack.getCount() : name;
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
