package com.autopilot.client.ui;

import com.autopilot.AutopilotMod;
import com.autopilot.client.AutopilotClient;
import com.autopilot.client.core.AutopilotSession;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

/**
 * HUD 调试叠加层：显示接管状态、AI 状态、当前任务、目标、错误，以及寻路路径小地图。
 * 用于定位「为什么卡住 / 为什么乱走」。
 *
 * 注意：26.3 的 HUD API 为 HudElementRegistry（hud 子包）+ GuiGraphicsExtractor + extractRenderState。
 */
public final class HudOverlay {
    private static final int ARGB_TEXT = 0xFFFFFFFF;
    private static final int ARGB_TITLE = 0xFFFFFF55;
    private static final int ARGB_ON = 0xFF55FF55;
    private static final int ARGB_OFF = 0xFFAAAAAA;
    private static final int ARGB_ERR = 0xFFFF5555;

    private HudOverlay() {
    }

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, AutopilotMod.id("overlay"), HudOverlay::extractRenderState);
    }

    private static void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        AutopilotSession s = AutopilotClient.session();
        if (s == null || !s.config().hudEnabled || mc.player == null || mc.font == null) {
            return;
        }

        int x = 4;
        int y = 4;
        g.fill(x - 2, y - 2, x + 230, y + 96, 0x80000000);

        g.text(mc.font, "[AutoPilot]", x, y, ARGB_TITLE, true);
        y += 10;
        g.text(mc.font, "接管: " + (s.isEnabled() ? "ON" : "OFF"), x, y, s.isEnabled() ? ARGB_ON : ARGB_OFF, true);
        y += 10;
        g.text(mc.font, "AI: " + (s.ai().isEnabled() ? "ON" : "OFF") + (s.ai().fallbackModelActive() ? " (备选)" : ""), x, y,
                s.ai().isEnabled() ? ARGB_ON : ARGB_OFF, true);
        y += 10;
        if (s.config().hudShowTask) {
            String task = s.queue().current() != null ? s.queue().current().describe() : "(无任务)";
            g.text(mc.font, "任务: " + task, x, y, ARGB_TEXT, true);
            y += 10;
        }
        if (s.config().hudShowObservation) {
            g.text(mc.font, "目标: " + s.ai().goal(), x, y, ARGB_TEXT, true);
            y += 10;
        }
        if (s.ai().lastError() != null) {
            g.text(mc.font, "错误: " + abbreviate(s.ai().lastError(), 40), x, y, ARGB_ERR, true);
            y += 10;
        }
        if (s.brain().planSize() > 0) {
            g.text(mc.font, "计划步骤: " + s.brain().planSize(), x, y, ARGB_TEXT, true);
            y += 10;
        }

        if (s.config().hudShowPath) {
            drawMinimap(g, mc, s);
        }
    }

    private static void drawMinimap(GuiGraphicsExtractor g, Minecraft mc, AutopilotSession s) {
        List<Vec3> pts = s.context().debugPath;
        if (pts == null || pts.isEmpty()) {
            return;
        }
        Vec3 p = mc.player.position();
        int size = 84;
        int cx = mc.getWindow().getGuiScaledWidth() - size - 6;
        int cy = 6;
        g.fill(cx - 2, cy - 2, cx + size + 2, cy + size + 2, 0x80000000);

        double scale = 4.0;
        int px = cx + size / 2;
        int py = cy + size / 2;
        for (Vec3 wp : pts) {
            int sx = px + (int) ((wp.x - p.x) * scale);
            int sy = py + (int) ((wp.z - p.z) * scale);
            if (sx >= cx && sx <= cx + size && sy >= cy && sy <= cy + size) {
                g.fill(sx, sy, sx + 2, sy + 2, ARGB_TITLE);
            }
        }
        g.fill(px, py, px + 3, py + 3, ARGB_ON);
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "null";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
