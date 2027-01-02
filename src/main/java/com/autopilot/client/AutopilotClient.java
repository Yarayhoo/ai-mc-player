package com.autopilot.client;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.autopilot.client.ai.ConfigStore;
import com.autopilot.client.core.AutopilotSession;
import com.autopilot.client.task.DropItemTask;
import com.autopilot.client.task.MineBlockTask;
import com.autopilot.client.task.MoveToTask;
import com.autopilot.client.task.UseItemOnEntityTask;
import com.autopilot.client.task.UseItemOnTask;
import com.autopilot.client.ui.HudOverlay;
import com.autopilot.client.ui.KeyBindings;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class AutopilotClient implements ClientModInitializer {
    private static AutopilotSession session;

    public static AutopilotSession session() {
        return session;
    }

    @Override
    public void onInitializeClient() {
        AutopilotConfig config = ConfigStore.load();
        session = new AutopilotSession(config);
        this.registerCommands();

        KeyBindings.register(
                () -> emergencyStop("紧急停止（键位触发）"),
                () -> {
                    session.config().hudTokenEnabled = !session.config().hudTokenEnabled;
                    LocalPlayer p = Minecraft.getInstance().player;
                    if (p != null) {
                        p.sendSystemMessage(Component.literal("[AutoPilot] token 显示已"
                                + (session.config().hudTokenEnabled ? "开启" : "关闭")));
                    }
                });
        HudOverlay.register();

        // 人工接管检测：AI 控制中打开任意界面（Esc 暂停/背包/聊天）即紧急交还
        ScreenEvents.AFTER_INIT.register((client, screen, firstInit, screenW) -> {
            if (session != null && session.isEnabled()) {
                AutopilotMod.LOGGER.info("[AutoPilot] 检测到玩家打开界面，紧急停止并交还控制。");
                session.emergencyStop();
            }
        });

        AutopilotMod.LOGGER.info("[AutoPilot] 客户端已就绪，输入 /autopilot 查看用法。");
    }

    public static void onPlayerAiStep(LocalPlayer player) {
        if (session != null) {
            session.tick(player);
        }
    }

    private static void emergencyStop(String reason) {
        if (session != null) {
            session.emergencyStop();
            LocalPlayer p = Minecraft.getInstance().player;
            if (p != null) {
                p.sendSystemMessage(Component.literal("[AutoPilot] " + reason + "，已交还控制权"));
            }
        }
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("autopilot")
                        .executes(ctx -> {
                            feedback(ctx.getSource(), "用法: /autopilot <on|off|toggle|status|stop|reload|mine|goto|interact|useEntity|watch|debug|tokens> 或 /autopilot ai <...>");
                            return 1;
                        })
                        .then(ClientCommands.literal("on").executes(ctx -> {
                            session.setEnabled(true);
                            feedback(ctx.getSource(), "AutoPilot 已开启（接管玩家控制）");
                            return 1;
                        }))
                        .then(ClientCommands.literal("off").executes(ctx -> {
                            session.setEnabled(false);
                            feedback(ctx.getSource(), "AutoPilot 已关闭（交还控制权）");
                            return 1;
                        }))
                        .then(ClientCommands.literal("toggle").executes(ctx -> {
                            session.toggle();
                            feedback(ctx.getSource(), "AutoPilot: " + (session.isEnabled() ? "开启" : "关闭"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("status").executes(ctx -> {
                            String cur = session.queue().current() == null ? "无" : session.queue().current().describe();
                            feedback(ctx.getSource(), "启用=" + session.isEnabled()
                                    + "，AI接管=" + session.ai().isEnabled()
                                    + "，待执行任务=" + session.queue().pendingCount()
                                    + "，当前任务=" + cur);
                            return 1;
                        }))
                        .then(ClientCommands.literal("stop").executes(ctx -> {
                            emergencyStop("停止");
                            return 1;
                        }))
                        .then(ClientCommands.literal("watch")
                                .executes(ctx -> {
                                    boolean on = !session.context().learning.isWatchMode();
                                    session.context().learning.setWatchMode(on);
                                    feedback(ctx.getSource(), "观察模式已" + (on ? "开启（正常游玩，模组静默学习）" : "关闭"));
                                    return 1;
                                })
                                .then(ClientCommands.literal("on").executes(ctx -> {
                                    session.context().learning.setWatchMode(true);
                                    feedback(ctx.getSource(), "观察模式已开启：正常游玩，模组静默学习并持久化");
                                    return 1;
                                }))
                                .then(ClientCommands.literal("off").executes(ctx -> {
                                    session.context().learning.setWatchMode(false);
                                    feedback(ctx.getSource(), "观察模式已关闭");
                                    return 1;
                                })))
                        .then(ClientCommands.literal("reload").executes(ctx -> {
                            AutopilotConfig fresh = ConfigStore.load();
                            ConfigStore.copyInto(fresh, session.config());
                            session.ai().onConfigChanged();
                            feedback(ctx.getSource(), "配置已从磁盘重新加载并即时生效");
                            return 1;
                        }))
                        .then(ClientCommands.literal("mine").executes(ctx -> {
                            BlockPos pos = lookedAtBlock(ctx.getSource().getPlayer());
                            if (pos == null) {
                                feedback(ctx.getSource(), "未看向任何方块");
                                return 0;
                            }
                            session.submit(new MineBlockTask(pos));
                            feedback(ctx.getSource(), "已提交挖掘任务: " + pos.toShortString());
                            return 1;
                        }))
                        .then(ClientCommands.literal("goto")
                                .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                                    double x = DoubleArgumentType.getDouble(ctx, "x");
                                                    double y = DoubleArgumentType.getDouble(ctx, "y");
                                                    double z = DoubleArgumentType.getDouble(ctx, "z");
                                                    session.submit(new MoveToTask(new Vec3(x, y, z)));
                                                    feedback(ctx.getSource(), "已提交移动任务: " + x + ", " + y + ", " + z);
                                                    return 1;
                                                })))))
                        .then(ClientCommands.literal("interact")
                                .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg())
                                                        .then(ClientCommands.argument("face", StringArgumentType.word()).executes(ctx -> {
                                                            BlockPos pos = BlockPos.containing(
                                                                    DoubleArgumentType.getDouble(ctx, "x"),
                                                                    DoubleArgumentType.getDouble(ctx, "y"),
                                                                    DoubleArgumentType.getDouble(ctx, "z"));
                                                            Direction face = parseFace(StringArgumentType.getString(ctx, "face"));
                                                            session.submit(new UseItemOnTask(pos, face, false));
                                                            feedback(ctx.getSource(), "已提交右键交互: " + pos.toShortString());
                                                            return 1;
                                                        }))))))
                        .then(ClientCommands.literal("useEntity")
                                .then(ClientCommands.argument("type", StringArgumentType.word()).executes(ctx -> {
                                    String type = StringArgumentType.getString(ctx, "type");
                                    session.submit(new UseItemOnEntityTask(type, 8.0));
                                    feedback(ctx.getSource(), "已提交右键实体: " + type);
                                    return 1;
                                })))
                        .then(ClientCommands.literal("drop").executes(ctx -> {
                            session.submit(new DropItemTask(-1));
                            feedback(ctx.getSource(), "已丢弃当前手持物品");
                            return 1;
                        }))
                        .then(ClientCommands.literal("debug").executes(ctx -> {
                            ctx.getSource().sendFeedback(Component.literal("[AutoPilot 诊断]\n" + session.context().debug.report()));
                            return 1;
                        }))
                        .then(ClientCommands.literal("tokens").executes(ctx -> {
                            feedback(ctx.getSource(), "Token 消耗：" + session.ai().tokenUsage().summary());
                            return 1;
                        }))
                        .then(aiCommands())
        ));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> aiCommands() {
        var ai = ClientCommands.literal("ai");
        ai.executes(ctx -> {
            aiStatus(ctx.getSource());
            return 1;
        });
        ai.then(ClientCommands.literal("on")
                .executes(ctx -> {
                    enableAi(ctx.getSource(), null);
                    return 1;
                })
                .then(ClientCommands.argument("goal", StringArgumentType.greedyString()).executes(ctx -> {
                    enableAi(ctx.getSource(), StringArgumentType.getString(ctx, "goal"));
                    return 1;
                })));
        ai.then(ClientCommands.literal("off").executes(ctx -> {
            disableAi(ctx.getSource());
            return 1;
        }));
        ai.then(ClientCommands.literal("status").executes(ctx -> {
            aiStatus(ctx.getSource());
            return 1;
        }));
        ai.then(ClientCommands.literal("goal")
                .then(ClientCommands.argument("goal", StringArgumentType.greedyString()).executes(ctx -> {
                    String goal = StringArgumentType.getString(ctx, "goal");
                    session.ai().setGoal(goal);
                    feedback(ctx.getSource(), "AI 目标已更新：" + goal);
                    return 1;
                })));
        ai.then(ClientCommands.literal("key")
                .then(ClientCommands.argument("key", StringArgumentType.string()).executes(ctx -> {
                    session.config().aiApiKey = StringArgumentType.getString(ctx, "key");
                    ConfigStore.save(session.config());
                    feedback(ctx.getSource(), "API Key 已保存（加密存储）");
                    return 1;
                })));
        ai.then(ClientCommands.literal("base")
                .then(ClientCommands.argument("url", StringArgumentType.string()).executes(ctx -> {
                    session.config().aiApiBaseUrl = StringArgumentType.getString(ctx, "url");
                    ConfigStore.save(session.config());
                    feedback(ctx.getSource(), "API 端点已更新：" + session.config().aiApiBaseUrl);
                    return 1;
                })));
        ai.then(ClientCommands.literal("model")
                .then(ClientCommands.argument("name", StringArgumentType.string()).executes(ctx -> {
                    session.config().aiModel = StringArgumentType.getString(ctx, "name");
                    ConfigStore.save(session.config());
                    feedback(ctx.getSource(), "模型已更新：" + session.config().aiModel);
                    return 1;
                })));
        return ai;
    }

    private static void enableAi(FabricClientCommandSource src, String goal) {
        if (goal != null && !goal.isBlank()) {
            session.ai().setGoal(goal);
        }
        session.config().aiEnabled = true;
        session.ai().setEnabled(true);
        session.setEnabled(true);
        ConfigStore.save(session.config());
        feedback(src, "AI 大模型接管已开启" + (goal != null && !goal.isBlank() ? "，目标：" + goal : ""));
    }

    private static void disableAi(FabricClientCommandSource src) {
        session.config().aiEnabled = false;
        session.setEnabled(false);
        ConfigStore.save(session.config());
        feedback(src, "AI 接管已关闭，控制权交还玩家");
    }

    private static void aiStatus(FabricClientCommandSource src) {
        AutopilotConfig c = session.config();
        String key = c.aiApiKey != null && !c.aiApiKey.isBlank() ? maskKey(c.aiApiKey) : "(未设置，读取环境变量)";
        String err = session.ai().lastError() == null ? "无" : session.ai().lastError();
        feedback(src, "AI接管=" + session.ai().isEnabled() + "，模型=" + c.aiModel + "，端点=" + c.aiApiBaseUrl + "，Key=" + key);
        feedback(src, "目标=" + session.ai().goal() + "，最近错误=" + err);
    }

    private static String maskKey(String key) {
        return key.length() <= 8 ? "***" : key.substring(0, 4) + "…" + key.substring(key.length() - 4);
    }

    private static Direction parseFace(String s) {
        if (s == null) {
            return null;
        }
        return switch (s.toLowerCase(java.util.Locale.ROOT)) {
            case "up" -> Direction.UP;
            case "down" -> Direction.DOWN;
            case "north" -> Direction.NORTH;
            case "south" -> Direction.SOUTH;
            case "east" -> Direction.EAST;
            case "west" -> Direction.WEST;
            default -> null;
        };
    }

    private BlockPos lookedAtBlock(LocalPlayer player) {
        if (player == null) {
            return null;
        }
        HitResult hit = player.pick(4.5, 0.0F, false);
        return hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult blockHit ? blockHit.getBlockPos() : null;
    }

    private static void feedback(FabricClientCommandSource source, String msg) {
        source.sendFeedback(Component.literal("[AutoPilot] " + msg));
    }
}
