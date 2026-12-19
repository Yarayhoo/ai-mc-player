package com.autopilot.client.ai;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * OpenAI 兼容 API 客户端：支持 SSE 流式（减少等待）与非流式回退。
 * 流式下正确重组 tool_call 的分片参数（按 index 累积）。
 */
public final class AiClient {
    private static final Gson GSON = new Gson();
    private static final Type MAP_TYPE = (new TypeToken<Map<String, Object>>() {
    }).getType();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15L)).build();

    /** 优先流式，端点不支持时回退非流式。 */
    public AiResult chat(AutopilotConfig cfg, List<Map<String, Object>> messages, List<Map<String, Object>> tools)
            throws IOException, InterruptedException {
        if (cfg.aiStreaming) {
            try {
                return chatStreaming(cfg, messages, tools);
            } catch (Exception e) {
                AutopilotMod.LOGGER.warn("[AutoPilot] 流式请求失败，回退非流式：{}", e.getMessage());
            }
        }
        return chatBlocking(cfg, messages, tools);
    }

    private AiResult chatBlocking(AutopilotConfig cfg, List<Map<String, Object>> messages, List<Map<String, Object>> tools)
            throws IOException, InterruptedException {
        HttpRequest req = buildRequest(cfg, messages, tools, false);
        HttpResponse<String> resp = this.http.send(req, BodyHandlers.ofString());
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return parse(resp.body());
        }
        throw new IOException("AI API HTTP " + resp.statusCode() + ": " + abbreviate(resp.body(), 400));
    }

    private AiResult chatStreaming(AutopilotConfig cfg, List<Map<String, Object>> messages, List<Map<String, Object>> tools)
            throws IOException, InterruptedException {
        HttpRequest req = buildRequest(cfg, messages, tools, true);
        HttpResponse<Stream<String>> resp = this.http.send(req, BodyHandlers.ofLines());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("AI API HTTP " + resp.statusCode() + " (stream)");
        }

        StringBuilder content = new StringBuilder();
        Map<Integer, ToolCallAccum> toolCalls = new LinkedHashMap<>();

        try (Stream<String> lines = resp.body()) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (line == null) {
                    continue;
                }
                String t = line.trim();
                if (!t.startsWith("data:")) {
                    continue;
                }
                String data = t.substring(5).trim();
                if (data.equals("[DONE]")) {
                    break;
                }
                try {
                    JsonObject obj = JsonParser.parseString(data).getAsJsonObject();
                    JsonArray choices = obj.getAsJsonArray("choices");
                    if (choices == null || choices.isEmpty()) {
                        continue;
                    }
                    JsonObject delta = choices.get(0).getAsJsonObject().getAsJsonObject("delta");
                    if (delta == null) {
                        continue;
                    }
                    if (delta.has("content") && !delta.get("content").isJsonNull()) {
                        content.append(delta.get("content").getAsString());
                    }
                    if (delta.has("tool_calls") && !delta.get("tool_calls").isJsonNull()) {
                        for (JsonElement e : delta.getAsJsonArray("tool_calls")) {
                            JsonObject tc = e.getAsJsonObject();
                            int idx = tc.has("index") ? tc.get("index").getAsInt() : 0;
                            ToolCallAccum acc = toolCalls.computeIfAbsent(idx, i -> new ToolCallAccum());
                            JsonObject fn = tc.getAsJsonObject("function");
                            if (fn != null) {
                                if (fn.has("name") && !fn.get("name").isJsonNull()) {
                                    acc.name = fn.get("name").getAsString();
                                }
                                if (fn.has("arguments") && !fn.get("arguments").isJsonNull()) {
                                    acc.args.append(fn.get("arguments").getAsString());
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // 跳过无法解析的行
                }
            }
        }

        List<AiAction> actions = new ArrayList<>();
        for (ToolCallAccum acc : toolCalls.values()) {
            if (acc.name == null) {
                continue;
            }
            Map<?, ?> args = acc.args.length() == 0 ? Map.of() : (Map<?, ?>) GSON.fromJson(acc.args.toString(), MAP_TYPE);
            actions.add(new AiAction(acc.name, (Map<String, Object>) (args == null ? Map.of() : args)));
        }
        String text = content.length() == 0 ? null : content.toString();
        return new AiResult(text, actions);
    }

    private HttpRequest buildRequest(AutopilotConfig cfg, List<Map<String, Object>> messages, List<Map<String, Object>> tools, boolean stream) {
        String endpoint = trimTrailingSlash(cfg.aiApiBaseUrl) + "/chat/completions";
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.aiModel);
        body.put("messages", messages);
        body.put("tools", tools);
        body.put("tool_choice", "auto");
        body.put("temperature", Double.valueOf(cfg.aiTemperature));
        body.put("max_tokens", Integer.valueOf(cfg.aiMaxTokens));
        body.put("stream", Boolean.valueOf(stream));
        String json = GSON.toJson(body);
        Builder rb = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis((long) cfg.aiHttpTimeoutMillis))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        String key = resolveApiKey(cfg);
        if (key != null && !key.isBlank()) {
            rb.header("Authorization", "Bearer " + key);
        }
        return rb.build();
    }

    private static AiResult parse(String body) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray choices = root.getAsJsonArray("choices");
        if (choices != null && !choices.isEmpty()) {
            JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
            String content = null;
            if (message != null && message.has("content") && !message.get("content").isJsonNull()) {
                content = message.get("content").getAsString();
            }
            ArrayList<AiAction> actions = new ArrayList<>();
            if (message != null && message.has("tool_calls") && !message.get("tool_calls").isJsonNull()) {
                for (JsonElement e : message.getAsJsonArray("tool_calls")) {
                    JsonObject tc = e.getAsJsonObject();
                    JsonObject fn = tc.getAsJsonObject("function");
                    if (fn != null) {
                        String name = fn.get("name").getAsString();
                        String argsJson = fn.has("arguments") && !fn.get("arguments").isJsonNull() ? fn.get("arguments").getAsString() : "{}";
                        Map<?, ?> args = GSON.fromJson(argsJson, MAP_TYPE);
                        actions.add(new AiAction(name, (Map<String, Object>) (args == null ? Map.of() : args)));
                    }
                }
            }
            return new AiResult(content, actions);
        }
        throw new IllegalStateException("AI 响应缺少 choices：" + abbreviate(body, 300));
    }

    static String resolveApiKey(AutopilotConfig cfg) {
        if (cfg.aiApiKey != null && !cfg.aiApiKey.isBlank()) {
            return cfg.aiApiKey.trim();
        }
        String env = System.getenv("AUTOPILOT_AI_KEY");
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        env = System.getenv("OPENAI_API_KEY");
        return env == null ? "" : env.trim();
    }

    private static String trimTrailingSlash(String url) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "null";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** 流式 tool_call 分片累积器。 */
    private static final class ToolCallAccum {
        String name;
        final StringBuilder args = new StringBuilder();
    }
}
