package com.autopilot.client.ui;

import com.autopilot.AutopilotConfig;
import com.autopilot.client.ai.ConfigStore;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 图形化配置面板（Cloth Config 风格）：编辑关键参数并即时保存/热更新。
 * 完整字段仍可通过 config/autopilot.json 或命令修改；本面板覆盖最常用项。
 */
public final class ConfigScreen extends Screen {
    private final AutopilotConfig config;
    private final Runnable onSave;

    private EditBox baseUrl;
    private EditBox apiKey;
    private EditBox model;
    private EditBox fallbackModel;

    public ConfigScreen(AutopilotConfig config, Runnable onSave) {
        super(Component.literal("AutoPilot 配置"));
        this.config = config;
        this.onSave = onSave;
    }

    @Override
    protected void init() {
        int w = 260;
        int fieldX = this.width / 2 - w - 40;
        int y = 36;

        this.baseUrl = textField(fieldX, y, w, "API 端点", this.config.aiApiBaseUrl);
        y += 48;
        this.apiKey = textField(fieldX, y, w, "API Key", this.config.aiApiKey);
        y += 48;
        this.model = textField(fieldX, y, w, "模型", this.config.aiModel);
        y += 48;
        this.fallbackModel = textField(fieldX, y, w, "备选模型", this.config.aiFallbackModel);

        int tx = this.width / 2 + 40;
        int ty = 36;
        this.addRenderableWidget(toggle(tx, ty, "AI 接管", () -> this.config.aiEnabled, v -> this.config.aiEnabled = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "SSE 流式", () -> this.config.aiStreaming, v -> this.config.aiStreaming = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "事件驱动", () -> this.config.aiEventDriven, v -> this.config.aiEventDriven = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "安全护栏", () -> this.config.safetyEnabled, v -> this.config.safetyEnabled = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "HUD 调试", () -> this.config.hudEnabled, v -> this.config.hudEnabled = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "Key 加密", () -> this.config.encryptApiKey, v -> this.config.encryptApiKey = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "异步寻路", () -> this.config.pathAsync, v -> this.config.pathAsync = v));
        ty += 24;
        this.addRenderableWidget(toggle(tx, ty, "跳点寻路", () -> this.config.pathJumpPoint, v -> this.config.pathJumpPoint = v));

        int by = this.height - 30;
        this.addRenderableWidget(Button.builder(Component.literal("保存并应用"), b -> this.applyAndSave())
                .bounds(this.width / 2 - 104, by, 100, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("完成"), b -> this.onClose())
                .bounds(this.width / 2 + 4, by, 100, 20).build());
    }

    private EditBox textField(int x, int y, int w, String label, String value) {
        this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
        }).bounds(x, y, w, 20).build());
        EditBox box = new EditBox(this.font, x, y + 22, w, 20, Component.literal(label));
        box.setMaxLength(256);
        box.setValue(value == null ? "" : value);
        this.addRenderableWidget(box);
        return box;
    }

    private Button toggle(int x, int y, String label, BooleanSupplier get, Consumer<Boolean> set) {
        Button b = Button.builder(Component.literal(""), btn -> {
            set.accept(!get.getAsBoolean());
            btn.setMessage(labelOf(label, get.getAsBoolean()));
        }).bounds(x, y, 150, 20).build();
        b.setMessage(labelOf(label, get.getAsBoolean()));
        return b;
    }

    private static Component labelOf(String label, boolean on) {
        return Component.literal(label + ": " + (on ? "开" : "关"));
    }

    @Override
    public void onClose() {
        this.applyAndSave();
        super.onClose();
    }

    private void applyAndSave() {
        if (this.baseUrl != null) {
            this.config.aiApiBaseUrl = this.baseUrl.getValue().trim();
        }
        if (this.apiKey != null) {
            this.config.aiApiKey = this.apiKey.getValue().trim();
        }
        if (this.model != null) {
            this.config.aiModel = this.model.getValue().trim();
        }
        if (this.fallbackModel != null) {
            this.config.aiFallbackModel = this.fallbackModel.getValue().trim();
        }
        ConfigStore.save(this.config);
        if (this.onSave != null) {
            this.onSave.run();
        }
    }
}
