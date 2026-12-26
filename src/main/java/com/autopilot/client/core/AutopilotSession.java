package com.autopilot.client.core;

import com.autopilot.AutopilotConfig;
import com.autopilot.AutopilotMod;
import com.autopilot.client.ai.AiAgent;
import com.autopilot.client.brain.BrainController;
import com.autopilot.client.diagnostics.MotionDiagnostics;
import com.autopilot.client.task.Task;
import com.autopilot.client.task.TaskResult;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * 会话中枢：驱动 tick 循环，串联「计划层 → 目标层 → 技能层」。
 * 处理世界切换重置、人工接管检测、任务执行与诊断。
 */
public final class AutopilotSession {
   private final AutopilotConfig config;
   private final TaskQueue queue = new TaskQueue();
   private final AutopilotContext context;
   private final BrainController brain;
   private final AiAgent ai;
   private final MotionDiagnostics diagnostics = new MotionDiagnostics();
   private volatile boolean enabled = false;
   private Object watchedTask;
   private int taskTicks;
   private int aiIdleTicks;
   private ClientLevel lastLevel;
   private boolean wasInScreen;

   public AutopilotSession(AutopilotConfig config) {
      this.config = config;
      this.context = new AutopilotContext(Minecraft.getInstance(), config);
      this.brain = new BrainController(this.context, this, this.context.safety);
      this.ai = new AiAgent(this.context, this, this.brain);
   }

   public boolean isEnabled() {
      return this.enabled;
   }

   public void setEnabled(boolean enabled) {
      this.enabled = enabled;
      if (!enabled) {
         this.queue.clear();
         this.context.mining.reset();
         this.ai.setEnabled(false);
         this.brain.clearPlan();
         this.context.learning.save(); // 关闭时持久化学习数据
         this.diagnostics.reset();
         this.watchedTask = null;
         this.taskTicks = 0;
         this.aiIdleTicks = 0;
      }
   }

   public void toggle() {
      this.setEnabled(!this.enabled);
   }

   /** 紧急停止（交还控制）。 */
   public void emergencyStop() {
      this.setEnabled(false);
   }

   /** 世界切换/断线时重置会话（任务队列、AI 历史、计划、寻路、安全登记）。 */
   public void onWorldChanged() {
      AutopilotMod.LOGGER.info("[AutoPilot] 检测到世界切换/断线，重置会话状态。");
      this.queue.clear();
      this.context.mining.reset();
      this.ai.resetForNewWorld();
      this.brain.clearPlan();
      this.context.safety.reset();
      this.context.learning.save();
      this.context.learning.reset();
      this.context.events.resetAll();
      this.diagnostics.reset();
      this.watchedTask = null;
      this.taskTicks = 0;
      this.aiIdleTicks = 0;
   }

   public AutopilotConfig config() {
      return this.config;
   }

   public TaskQueue queue() {
      return this.queue;
   }

   public AutopilotContext context() {
      return this.context;
   }

   public BrainController brain() {
      return this.brain;
   }

   public AiAgent ai() {
      return this.ai;
   }

   public void submit(Task task) {
      this.queue.enqueue(task);
   }

   public void stop() {
      this.setEnabled(false);
   }

   public void tick(LocalPlayer player) {
      Minecraft mc = Minecraft.getInstance();
      ClientLevel lvl = mc.level;

      // 世界切换检测
      if (lvl != this.lastLevel) {
         this.lastLevel = lvl;
         if (lvl != null) {
            this.onWorldChanged();
         }
      }

      // 人工接管检测：AI 控制中打开任意界面（Esc 暂停、背包、聊天）即紧急交还
      boolean inScreen = mc.screen != null;
      if (this.enabled && inScreen && !this.wasInScreen) {
         AutopilotMod.LOGGER.info("[AutoPilot] 检测到玩家打开界面，紧急停止并交还控制。");
         player.sendSystemMessage(Component.literal("[AutoPilot] 已交还控制（检测到玩家介入）"));
         this.emergencyStop();
      }
      this.wasInScreen = inScreen;

      if (!this.enabled) {
         return;
      }

      if (mc.player != player || mc.level == null) {
         return;
      }

      this.context.movement.reset();
      this.context.rotation.reset();

      // 内置学习系统：采样奖励、标记已探索、周期性持久化
      this.context.learning.onTick(this.context);

      // 计划层：事件检测 + 本地规则反射
      boolean llmNeeded = this.brain.tick();
      if (this.context.events.consume(this.context.events.hostileSpotted)
         || this.context.events.consume(this.context.events.healthDropped)
         || this.context.events.consume(this.context.events.nightfall)
         || this.context.events.consume(this.context.events.stuck)
         || this.context.events.consume(this.context.events.taskFailed)
         || this.context.events.consume(this.context.events.goalChanged)) {
         llmNeeded = true;
      }

      // 目标层：AI 决策（事件驱动）
      this.ai.onTick(llmNeeded);

      // 技能层：执行当前任务
      Task task = this.queue.advance();
      String taskDesc = task != null ? task.describe() : "(无任务)";
      TaskResult result;
      if (task != null && (result = task.tick(this.context)) != TaskResult.RUNNING) {
         AutopilotMod.LOGGER.info("[AutoPilot] 任务结束（{}）：{}", result, task.describe());
         if (result == TaskResult.FAILURE) {
            this.context.events.taskFailed.set(true);
            player.sendSystemMessage(Component.literal("[AutoPilot] 任务失败（" + result + "）：" + task.describe()));
         }
         this.context.learning.onTaskEnd(result == TaskResult.SUCCESS, task.describe());
         this.queue.finishCurrent();
      }

      // 任务超时警告
      if (task != null && task == this.watchedTask) {
         this.taskTicks++;
         if (this.taskTicks > 0 && this.taskTicks % 600 == 0) {
            String msg = "[AutoPilot 警告] 任务已执行 " + this.taskTicks / 20 + " 秒仍未完成：" + taskDesc
               + "\n  可能原因：目标不可达、寻路死循环、AI 决策反复取消";
            AutopilotMod.LOGGER.warn(msg.replace("\n", " | "));
            player.sendSystemMessage(Component.literal(msg));
            this.context.events.stuck.set(true);
            this.context.learning.onStuck();
         }
      } else {
         this.watchedTask = task;
         this.taskTicks = 0;
      }

      // AI 停滞警告
      if (this.ai.isEnabled() && task == null) {
         this.aiIdleTicks++;
         if (this.aiIdleTicks == 300) {
            String msg = "[AutoPilot 警告] AI 已接管 15 秒但未产生任何任务，可能 LLM 请求失败/超时或无法解析目标\n  最近错误: "
               + (this.ai.lastError() == null ? "(无)" : this.ai.lastError());
            AutopilotMod.LOGGER.warn(msg.replace("\n", " | "));
            player.sendSystemMessage(Component.literal(msg));
         } else if (this.aiIdleTicks > 0 && this.aiIdleTicks % 600 == 0) {
            player.sendSystemMessage(Component.literal("[AutoPilot 警告] AI 仍停滞中（" + this.aiIdleTicks / 20 + " 秒无任务）"));
         }
      } else {
         this.aiIdleTicks = 0;
      }

      this.context.movement.apply(player);
      this.context.rotation.apply(player);
      this.diagnostics.sample(player, this.context.movement.hasIntent(), this.context.movement.jumpRequested());
      String report = this.diagnostics.check(player, taskDesc);
      if (report != null) {
         String full = report + "\n" + this.controlDebugLine(player);
         AutopilotMod.LOGGER.warn(full.replace("\n", " | "));
         player.sendSystemMessage(Component.literal(full));
         this.context.events.stuck.set(true);
         this.context.learning.onStuck();
      }
   }

   private String controlDebugLine(LocalPlayer player) {
      return String.format(
         Locale.ROOT,
         "  [调试] 目标yaw=%.1f 当前yaw=%.1f 参考yaw=%.1f | 移动目标=(%.2f, %.2f) fwd=%.2f strafe=%.2f | 旋转激活=%s",
         this.context.rotation.targetYaw(),
         player.getYRot(),
         this.context.movement.lastReferenceYaw(),
         this.context.movement.lastTargetX(),
         this.context.movement.lastTargetZ(),
         this.context.movement.forward(),
         this.context.movement.left(),
         this.context.rotation.isActive()
      );
   }

   public String debugReport(LocalPlayer player) {
      String taskDesc = this.queue.current() != null ? this.queue.current().describe() : "(无任务)";
      return this.diagnostics.snapshot(player, taskDesc, this.context.movement.hasIntent()) + "\n" + this.controlDebugLine(player);
   }
}
