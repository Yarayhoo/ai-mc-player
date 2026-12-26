package com.autopilot.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

/**
 * 键位注册：打开配置面板（默认 K）与紧急停止（默认 F10）。
 * 注意：Minecraft 26.3 起输入从 GLFW 迁移到 SDL，键位常量使用 vanilla 的 InputConstants。
 */
public final class KeyBindings {
    private KeyBindings() {
    }

    public static final KeyMapping OPEN_GUI = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.autopilot.gui", InputConstants.KEY_K, KeyMapping.Category.MISC));
    public static final KeyMapping EMERGENCY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.autopilot.emergency", InputConstants.KEY_F10, KeyMapping.Category.MISC));

    public static void register(Runnable onOpenGui, Runnable onEmergency) {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (OPEN_GUI.consumeClick()) {
                onOpenGui.run();
            }
            while (EMERGENCY.consumeClick()) {
                onEmergency.run();
            }
        });
    }
}
