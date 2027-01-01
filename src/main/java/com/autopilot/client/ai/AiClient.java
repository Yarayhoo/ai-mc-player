package com.autopilot.client.ai;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * OpenAI 兼容 API 客户端：支持 SSE 流式（减少等待）与非流式回退。
 *
 * <p>v0.6.1 起<b>不再下发 function-calling 工具 schema</b>：请求只带 system prompt + 观测摘要 + 记忆，
 * LLM 直接回复一份结构化计划 JSON 文本（{@link PlanParser} 负责解析），每请求省约 2000 token。</p>
 */
public final class AiClient {
    private static final Gson GSON = new Gson();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15L)).build();
    private final TokenUsage tokenUsage = new TokenUsage();

    /** token 消耗统计（供游戏内展示）。 */
    public TokenUsage tokenUsage() {
        return this.tokenUsage;
    }

    /** 优先流式，端点不支持时回退非流式。 */
    public AiResult chat(AutopilotConfig cfg, List<Map<String, Object>> messages)
            throws IOException, InterruptedException {
        if (cfg.aiStreaming) {
            try {
                return chatStreaming(cfg, messages);
            } catch (Exception e) {
                AutopilotMod.LOGGER.warn("[AutoPilot] 流式请求失败，回退非流式：{}", e.getMessage());
            }
        }
        return chatBlocking(cfg, messages);
    }

    private AiResult chatBlocking(AutopilotConfig cfg, List<Map<String, Object>> messages)
            throws IOException, InterruptedException {
        HttpRequest req = buildRequest(cfg, messages, false);
        HttpResponse<String> resp = this.http.send(req, BodyHandlers.ofString());
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return parse(resp.body());
        }
        throw new IOException("AI API HTTP " + resp.statusCode() + ": " + abbreviate(resp.body(), 400));
    }

    private AiResult chatStreaming(AutopilotConfig cfg, List<Map<String, Object>> messages)
            throws IOException, InterruptedException {
        HttpRequest req = buildRequest(cfg, messages, true);
        HttpResponse<Stream<String>> resp = this.http.send(req, BodyHandlers.ofLines());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("AI API HTTP " + resp.statusCode() + " (stream)");
        }

        StringBuilder content = new StringBuilder();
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
                    extractUsage(obj); // 最后一个 chunk 可能只有 usage 字段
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
                } catch (Exception ignored) {
                    // 跳过无法解析的行
                }
            }
        }
        return new AiResult(content.length() == 0 ? null : content.toString(), List.of());
    }

    private HttpRequest buildRequest(AutopilotConfig cfg, List<Map<String, Object>> messages, boolean stream) {
        String endpoint = trimTrailingSlash(cfg.aiApiBaseUrl) + "/chat/completions";
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.aiModel);
        body.put("messages", messages);
        body.put("temperature", Double.valueOf(cfg.aiTemperature));
        body.put("max_tokens", Integer.valueOf(cfg.aiMaxTokens));
        body.put("stream", Boolean.valueOf(stream));
        if (stream) {
            body.put("stream_options", java.util.Map.of("include_usage", true));
        }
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

    private AiResult parse(String body) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        extractUsage(root);
        JsonArray choices = root.getAsJsonArray("choices");
        if (choices != null && !choices.isEmpty()) {
            JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
            String content = null;
            if (message != null && message.has("content") && !message.get("content").isJsonNull()) {
                content = message.get("content").getAsString();
            }
            return new AiResult(content, List.of());
        }
        throw new IllegalStateException("AI 响应缺少 choices：" + abbreviate(body, 300));
    }

    /** 从响应 JSON 提取 usage 字段并累计 token 消耗。 */
    private void extractUsage(JsonObject root) {
        if (!root.has("usage") || root.get("usage").isJsonNull()) {
            return;
        }
        JsonObject usage = root.getAsJsonObject("usage");
        long prompt = usage.has("prompt_tokens") && !usage.get("prompt_tokens").isJsonNull()
                ? usage.get("prompt_tokens").getAsLong() : 0L;
        long completion = usage.has("completion_tokens") && !usage.get("completion_tokens").isJsonNull()
                ? usage.get("completion_tokens").getAsLong() : 0L;
        this.tokenUsage.add(prompt, completion);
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
}
