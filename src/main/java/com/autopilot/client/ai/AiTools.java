package com.autopilot.client.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** LLM 可用工具（函数）定义，随 chat 请求的 tools 参数下发。 */
public final class AiTools {
    private AiTools() {
    }

    public static List<Map<String, Object>> definitions() {
        ArrayList<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("moveTo", "寻路移动到指定世界坐标（在地面移动，可跨台阶、绕障碍）。",
                params("x", "number", "目标 X 坐标", "y", "number", "目标 Y 坐标", "z", "number", "目标 Z 坐标")));
        tools.add(tool("mineBlock", "走到并挖掘指定坐标处的方块（如树木、矿石、泥土）。",
                params("x", "integer", "方块 X", "y", "integer", "方块 Y", "z", "integer", "方块 Z")));
        tools.add(tool("placeBlock", "把快捷栏中的方块放置到指定空位（自动选择相邻支撑面）。",
                params("x", "integer", "放置位置 X", "y", "integer", "放置位置 Y", "z", "integer", "放置位置 Z")));
        tools.add(tool("useItemOn", "对指定坐标处的方块使用手中物品（如打开箱子、点击床、按按钮）。",
                params("x", "integer", "方块 X", "y", "integer", "方块 Y", "z", "integer", "方块 Z")));
        tools.add(tool("interactBlock",
                "对指定坐标处方块的指定面右键（打开容器、开关门、按按钮、拉动拉杆等）。face 可选：up/down/north/south/east/west；crouch 可选：放置/交互时是否潜行。",
                "{\"type\":\"object\",\"properties\":{"
                        + "\"x\":{\"type\":\"integer\",\"description\":\"方块 X\"},"
                        + "\"y\":{\"type\":\"integer\",\"description\":\"方块 Y\"},"
                        + "\"z\":{\"type\":\"integer\",\"description\":\"方块 Z\"},"
                        + "\"face\":{\"type\":\"string\",\"description\":\"点击的面，up/down/north/south/east/west\"},"
                        + "\"crouch\":{\"type\":\"boolean\",\"description\":\"是否潜行\"}},"
                        + "\"required\":[\"x\",\"y\",\"z\"]}"));
        tools.add(tool("useItemOnEntity",
                "对附近指定类型的实体右键（喂食动物、与村民交易、给马装鞍等）。target 为实体类型关键词，如 cow/villager/sheep/horse/pig/chicken，或 nearest 表示最近任意实体。",
                "{\"type\":\"object\",\"properties\":{"
                        + "\"target\":{\"type\":\"string\",\"description\":\"实体类型关键词或 nearest\"},"
                        + "\"radius\":{\"type\":\"number\",\"description\":\"搜索半径，默认 8\"}},"
                        + "\"required\":[\"target\"]}"));
        tools.add(tool("selectSlot", "选择快捷栏槽位（0-8）。",
                params("slot", "integer", "快捷栏槽位 0-8")));
        tools.add(tool("useItem", "使用当前手持物品（如吃东西、喝药水、放箭）。"));
        tools.add(tool("dropItem", "丢弃物品。slot 可选（0-8，缺省丢弃当前手持；-1 丢弃整组当前手持）。",
                "{\"type\":\"object\",\"properties\":{\"slot\":{\"type\":\"integer\",\"description\":\"快捷栏槽位 0-8，缺省为当前手持\"}}}"));
        tools.add(tool("swapHands", "交换主手与副手物品（F 键）。"));
        tools.add(tool("holdUse", "持续使用当前手持物品指定 tick（如进食、蓄力拉弓）。",
                "{\"type\":\"object\",\"properties\":{\"ticks\":{\"type\":\"integer\",\"description\":\"持续 tick 数，默认 40（约 2 秒）\"}}}"));
        tools.add(tool("sneak", "潜行/取消潜行（用于边缘安全放置或避免坠落）。",
                "{\"type\":\"object\",\"properties\":{\"sneak\":{\"type\":\"boolean\",\"description\":\"true 潜行，false 取消\"}}}"));
        tools.add(tool("attackNearest", "攻击并追击最近的敌对生物（僵尸、骷髅、苦力怕等）。"));
        tools.add(tool("jump", "原地跳跃。", params("ticks", "integer", "持续跳跃的 tick 数，默认 8")));
        tools.add(tool("wait", "原地等待指定 tick 数（20 tick = 1 秒）。", params("ticks", "integer", "等待 tick 数，默认 20")));
        tools.add(tool("setGoal", "更新当前长期目标（自然语言描述）。", params("goal", "string", "新的长期目标")));
        tools.add(tool("stop", "停止 AI 接管，交还玩家控制。"));
        return tools;
    }

    private static Map<String, Object> tool(String name, String description) {
        return tool(name, description, "{\"type\":\"object\",\"properties\":{}}");
    }

    private static Map<String, Object> tool(String name, String description, String paramsJson) {
        JsonObject parameters = JsonParser.parseString(paramsJson).getAsJsonObject();
        LinkedHashMap<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name);
        fn.put("description", description);
        fn.put("parameters", parameters);
        LinkedHashMap<String, Object> t = new LinkedHashMap<>();
        t.put("type", "function");
        t.put("function", fn);
        return t;
    }

    private static String params(String... triplets) {
        StringBuilder props = new StringBuilder("{");
        StringBuilder required = new StringBuilder("[");
        boolean first = true;
        for (int i = 0; i + 2 < triplets.length; i += 3) {
            String name = triplets[i];
            String type = triplets[i + 1];
            String desc = triplets[i + 2];
            if (!first) {
                props.append(",");
                required.append(",");
            }
            first = false;
            props.append("\"").append(name).append("\":{\"type\":\"").append(type).append("\",\"description\":\"").append(desc).append("\"}");
            required.append("\"").append(name).append("\"");
        }
        props.append("}");
        required.append("]");
        return "{\"type\":\"object\",\"properties\":" + props + ",\"required\":" + required + "}";
    }
}
