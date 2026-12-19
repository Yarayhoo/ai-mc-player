package com.autopilot.client.ui;

import com.autopilot.AutopilotMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;

/**
 * 键位注册：打开配置面板（默认 K）与紧急停止（默认 F10）。
 * 注意：Minecraft 26.3 起输入从 GLFW 迁移到 SDL，键位常量使用 vanilla 的 InputConstants。
 */
public final class KeyBindings {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(AutopilotMod.id("main"));

    public static final KeyMapping OPEN_GUI = KeyBindingHelper.registerKeyBinding(
            new KeyMapping("key.autopilot.gui", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, CATEGORY));
    public static final KeyMapping EMERGENCY = KeyBindingHelper.registerKeyBinding(
            new KeyMapping("key.autopilot.emergency", InputConstants.Type.KEYBOARD, InputConstants.KEY_F10, CATEGORY));

    private KeyBindings() {
    }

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
