package com.autopilot.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

/**
 * 键位注册：仅保留紧急停止（F10，安全刚需）。
 * 配置面板 K 键已移除，配置完全靠 config/autopilot.json 与 /autopilot 命令。
 * 注意：Minecraft 26.3 起输入从 GLFW 迁移到 SDL，键位常量使用 vanilla 的 InputConstants。
 */
public final class KeyBindings {
    private KeyBindings() {
    }

    public static final KeyMapping EMERGENCY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.autopilot.emergency", InputConstants.KEY_F10, KeyMapping.Category.MISC));

    public static void register(Runnable onEmergency) {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (EMERGENCY.consumeClick()) {
                onEmergency.run();
            }
        });
    }
}
