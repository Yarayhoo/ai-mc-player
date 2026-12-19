package com.autopilot.client.ai;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import net.minecraft.client.Minecraft;

/**
 * 配置读写：字段级反射 + API Key 加密存储（AES-GCM，密钥派生自本机用户名）。
 * 加密失败自动回退明文并告警，避免无法读取导致配置失效。
 */
public final class ConfigStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String ENC_PREFIX = "enc:v1:";
    private static final int IV_LEN = 12;

    private ConfigStore() {
    }

    public static AutopilotConfig load() {
        AutopilotConfig cfg = new AutopilotConfig();
        Path path = path();
        if (!Files.exists(path)) {
            return cfg;
        }
        try {
            String text = Files.readString(path);
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            for (Field f : AutopilotConfig.class.getFields()) {
                if (obj.has(f.getName())) {
                    try {
                        f.set(cfg, GSON.fromJson(obj.get(f.getName()), f.getGenericType()));
                    } catch (IllegalAccessException e) {
                        AutopilotMod.LOGGER.warn("[AutoPilot] 配置字段 {} 读取失败：{}", f.getName(), e.getMessage());
                    }
                }
            }
            if (cfg.aiApiKey != null && cfg.aiApiKey.startsWith(ENC_PREFIX)) {
                String dec = decrypt(cfg.aiApiKey.substring(ENC_PREFIX.length()));
                cfg.aiApiKey = dec == null ? "" : dec;
            }
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 读取配置失败，使用默认值：{}", e.getMessage());
        }
        return cfg;
    }

    public static void save(AutopilotConfig cfg) {
        try {
            Path path = path();
            Files.createDirectories(path.getParent());
            AutopilotConfig copy = shallowCopy(cfg);
            if (copy.encryptApiKey && copy.aiApiKey != null && !copy.aiApiKey.isBlank()) {
                copy.aiApiKey = ENC_PREFIX + encrypt(copy.aiApiKey);
            }
            Files.writeString(path, GSON.toJson(copy));
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 保存配置失败：{}", e.getMessage());
        }
    }

    private static AutopilotConfig shallowCopy(AutopilotConfig src) {
        AutopilotConfig c = new AutopilotConfig();
        copyInto(src, c);
        return c;
    }

    /** 把 src 的字段复制到 dst（用于热更新：把磁盘配置合并到运行中的配置对象）。 */
    public static void copyInto(AutopilotConfig src, AutopilotConfig dst) {
        for (Field f : AutopilotConfig.class.getFields()) {
            try {
                f.set(dst, f.get(src));
            } catch (IllegalAccessException ignored) {
            }
        }
    }

    private static Path path() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("autopilot.json");
    }

    // ---- AES-GCM 加解密 ----

    private static SecretKeySpec key() throws Exception {
        byte[] salt = "autopilot-key-v1".getBytes(StandardCharsets.UTF_8);
        byte[] user = System.getProperty("user.name", "unknown").getBytes(StandardCharsets.UTF_8);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(salt);
        md.update(user);
        return new SecretKeySpec(md.digest(), "AES");
    }

    private static String encrypt(String plain) {
        try {
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(ct);
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 加密 API Key 失败，退回明文：{}", e.getMessage());
            return plain;
        }
    }

    private static String decrypt(String payload) {
        try {
            String[] parts = payload.split(":", 2);
            if (parts.length != 2) {
                return null;
            }
            byte[] iv = Base64.getDecoder().decode(parts[0]);
            byte[] ct = Base64.getDecoder().decode(parts[1]);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            AutopilotMod.LOGGER.warn("[AutoPilot] 解密 API Key 失败（可能换了用户/文件损坏），已置空：{}", e.getMessage());
            return null;
        }
    }
}
