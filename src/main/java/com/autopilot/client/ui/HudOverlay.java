package com.autopilot.client.ui;

import com.autopilot.AutopilotMod;
import com.autopilot.client.AutopilotClient;
import com.autopilot.client.ai.TokenUsage;
import com.autopilot.client.core.AutopilotSession;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 轻量 HUD：常驻显示 AI 开关 + token 消耗（F9 快捷键开关）。
 * 调试/寻路等详细信息仍走 /autopilot debug 聊天栏，这里只保留最关心的 token 计数。
 */
public final class HudOverlay {
    private static final int ARGB_BG = 0x80000000;
    private static final int ARGB_TEXT = 0xFFFFFFFF;
    private static final int ARGB_ON = 0xFF55FF55;
    private static final int ARGB_OFF = 0xFFAAAAAA;

    private HudOverlay() {
    }

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, AutopilotMod.id("overlay"), HudOverlay::extractRenderState);
    }

    private static void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        AutopilotSession s = AutopilotClient.session();
        if (s == null || !s.config().hudTokenEnabled || mc.player == null || mc.font == null) {
            return;
        }

        TokenUsage tu = s.ai().tokenUsage();
        boolean aiOn = s.ai().isEnabled();
        String line1 = "[AutoPilot] AI:" + (aiOn ? "开" : "关") + " | Token:" + tu.total();
        String line2 = tu.requests() > 0
                ? "输入 " + tu.promptTokens() + " / 输出 " + tu.completionTokens() + " / " + tu.requests() + " 次"
                : "尚未请求 LLM";

        int x = 4;
        int y = 4;
        int w = 220;
        g.fill(x - 2, y - 2, x + w, y + 24, ARGB_BG);
        g.text(mc.font, line1, x, y, aiOn ? ARGB_ON : ARGB_OFF, true);
        g.text(mc.font, line2, x, y + 11, ARGB_TEXT, true);
    }
}
