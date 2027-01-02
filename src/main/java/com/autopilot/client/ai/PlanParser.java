package com.autopilot.client.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 LLM 直接输出的「结构化计划 JSON」解析为动作列表，替代 function-calling 的 tool_calls 解析。
 *
 * <p>去掉 function-calling 后，每请求省下约 2000 token 的工具 schema；LLM 只输出一份子目标清单：</p>
 * <pre>{@code
 * {"steps":[{"action":"moveTo","x":10,"y":64,"z":20},{"action":"mineBlock","x":10,"y":65,"z":20}]}
 * }</pre>
 */
public final class PlanParser {
    private static final Gson GSON = new Gson();

    private PlanParser() {
    }

    /** 解析 LLM 的候选选择输出 {@code {"pick":[id,...]}}，返回候选 id 列表。 */
    public static List<Integer> parsePicks(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String json = extractJson(content);
        if (json == null) {
            return List.of();
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray()) {
                List<Integer> picks = new ArrayList<>();
                for (JsonElement e : root.getAsJsonArray()) {
                    if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
                        picks.add(e.getAsInt());
                    }
                }
                return picks;
            }
            JsonObject obj = root.getAsJsonObject();
            if (obj.has("pick") && obj.get("pick").isJsonArray()) {
                List<Integer> picks = new ArrayList<>();
                for (JsonElement e : obj.getAsJsonArray("pick")) {
                    if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
                        picks.add(e.getAsInt());
                    }
                }
                return picks;
            }
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    public static List<AiAction> parse(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String json = extractJson(content);
        if (json == null) {
            return List.of();
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray()) {
                return parseSteps(root.getAsJsonArray());
            }
            JsonObject obj = root.getAsJsonObject();
            if (obj.has("steps") && obj.get("steps").isJsonArray()) {
                return parseSteps(obj.getAsJsonArray("steps"));
            }
            if (obj.has("action")) {
                List<AiAction> one = new ArrayList<>(1);
                one.add(toAction(obj));
                return one;
            }
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<AiAction> parseSteps(JsonArray steps) {
        List<AiAction> out = new ArrayList<>();
        for (JsonElement e : steps) {
            if (!e.isJsonObject()) {
                continue;
            }
            AiAction a = toAction(e.getAsJsonObject());
            if (a != null) {
                out.add(a);
            }
        }
        return out;
    }

    private static AiAction toAction(JsonObject o) {
        String action = null;
        if (o.has("action") && !o.get("action").isJsonNull()) {
            action = o.get("action").getAsString();
        } else if (o.has("name") && !o.get("name").isJsonNull()) {
            action = o.get("name").getAsString();
        }
        if (action == null || action.isBlank()) {
            return null;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> en : o.entrySet()) {
            String k = en.getKey();
            if ("action".equals(k) || "name".equals(k)) {
                continue;
            }
            args.put(k, GSON.fromJson(en.getValue(), Object.class));
        }
        return new AiAction(action, args);
    }

    /** 从 LLM 回复里提取 JSON：兼容被 markdown 代码块包裹或夹杂解释文本的情况。 */
    private static String extractJson(String content) {
        String s = content.trim();
        int brace = s.indexOf('{');
        int bracket = s.indexOf('[');
        int start;
        if (brace < 0) {
            start = bracket;
        } else if (bracket < 0) {
            start = brace;
        } else {
            start = Math.min(brace, bracket);
        }
        if (start < 0) {
            return null;
        }
        int endBrace = s.lastIndexOf('}');
        int endBracket = s.lastIndexOf(']');
        int end = Math.max(endBrace, endBracket);
        if (end <= start) {
            return null;
        }
        return s.substring(start, end + 1);
    }
}
