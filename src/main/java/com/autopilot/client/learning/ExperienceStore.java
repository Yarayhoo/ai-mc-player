package com.autopilot.client.learning;

import com.autopilot.AutopilotMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;

/** 学习模型与空间记忆的本地持久化（config/autopilot-learning.json）。 */
public final class ExperienceStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_DOUBLE = new TypeToken<Map<String, double[]>>() {
    }.getType();
    private static final Type MAP_INT = new TypeToken<Map<String, int[]>>() {
    }.getType();
    private static final Type SET_STR = new TypeToken<Set<String>>() {
    }.getType();

    private ExperienceStore() {
    }

    public static void save(BanditModel bandit, QTable qtable, SpatialMemory memory, PolicyNetwork policy) {
        try {
            Path path = path();
            Files.createDirectories(path.getParent());
            JsonObject root = new JsonObject();
            root.add("banditValues", GSON.toJsonTree(bandit.snapshot()));
            root.add("banditCounts", GSON.toJsonTree(bandit.countSnapshot()));
            root.add("qTable", GSON.toJsonTree(qtable.snapshot()));
            root.add("policy", GSON.toJsonTree(policy.snapshot()));
            root.add("hazards", GSON.toJsonTree(memory.hazardSnapshot()));
            root.add("resources", GSON.toJsonTree(memory.resourceSnapshot()));
            Files.writeString(path, GSON.toJson(root));
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 保存学习数据失败：{}", e.getMessage());
        }
    }

    public static void load(BanditModel bandit, QTable qtable, SpatialMemory memory, PolicyNetwork policy) {
        Path path;
        try {
            path = path();
        } catch (Exception e) {
            return; // 游戏目录尚未就绪，跳过加载
        }
        if (!Files.exists(path)) {
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (root.has("banditValues")) {
                Map<String, double[]> v = GSON.fromJson(root.get("banditValues"), MAP_DOUBLE);
                Map<String, int[]> c = root.has("banditCounts") ? GSON.fromJson(root.get("banditCounts"), MAP_INT) : null;
                bandit.restore(v, c);
            }
            if (root.has("qTable")) {
                Map<String, double[]> q = GSON.fromJson(root.get("qTable"), MAP_DOUBLE);
                qtable.restore(q);
            }
            if (root.has("policy")) {
                double[][] p = GSON.fromJson(root.get("policy"), double[][].class);
                policy.restore(p);
            }
            if (root.has("hazards")) {
                Set<String> h = GSON.fromJson(root.get("hazards"), SET_STR);
                memory.restoreHazards(h);
            }
            if (root.has("resources")) {
                Set<String> r = GSON.fromJson(root.get("resources"), SET_STR);
                memory.restoreResources(r);
            }
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 读取学习数据失败：{}", e.getMessage());
        }
    }

    private static Path path() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("autopilot-learning.json");
    }
}
