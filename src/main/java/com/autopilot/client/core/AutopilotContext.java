package com.autopilot.client.core;

import com.autopilot.AutopilotConfig;
import com.autopilot.client.action.CombatController;
import com.autopilot.client.action.InventoryManager;
import com.autopilot.client.action.MiningController;
import com.autopilot.client.control.InteractionController;
import com.autopilot.client.control.MovementController;
import com.autopilot.client.control.RotationController;
import com.autopilot.client.learning.LearningSystem;
import com.autopilot.client.pathfinding.AsyncPathfinder;
import com.autopilot.client.perception.WorldScanner;
import com.autopilot.client.safety.SafetyGuardrails;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

/** 聚合所有控制器的运行上下文，供任务、AI、计划层共享。 */
public final class AutopilotContext {
   public final Minecraft minecraft;
   public final AutopilotConfig config;
   public final MovementController movement;
   public final RotationController rotation;
   public final InteractionController interaction;
   public final MiningController mining;
   public final InventoryManager inventory;
   public final CombatController combat;
   public final WorldScanner scanner;
   public final AsyncPathfinder pathfinder;
   public final SafetyGuardrails safety;
   public final LearningSystem learning;
   public final EventBus events = new EventBus();

   /** 调试用：最近一次寻路路径（供 HUD 小地图显示）。 */
   public volatile java.util.List<net.minecraft.world.phys.Vec3> debugPath;

   public AutopilotContext(Minecraft minecraft, AutopilotConfig config) {
      this.minecraft = minecraft;
      this.config = config;
      this.movement = new MovementController();
      this.rotation = new RotationController();
      this.interaction = new InteractionController(minecraft);
      this.mining = new MiningController();
      this.inventory = new InventoryManager(minecraft);
      this.combat = new CombatController();
      this.scanner = new WorldScanner(minecraft);
      this.pathfinder = new AsyncPathfinder();
      this.safety = new SafetyGuardrails(config);
      this.learning = new LearningSystem(config);
   }

   public LocalPlayer player() {
      return this.minecraft.player;
   }

   public ClientLevel level() {
      return this.minecraft.level;
   }
}
