package com.autopilot.client.action;

import com.autopilot.client.core.AutopilotContext;
import com.autopilot.client.task.TaskResult;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class MiningController {
   private BlockPos target;
   private boolean breaking;

   public MiningController setTarget(BlockPos pos) {
      this.target = pos;
      return this;
   }

   public BlockPos target() {
      return this.target;
   }

   public void reset() {
      this.target = null;
      this.breaking = false;
   }

   public TaskResult tick(AutopilotContext ctx) {
      if (this.target == null) {
         return TaskResult.FAILURE;
      } else {
         LocalPlayer player = ctx.player();
         ClientLevel level = ctx.level();
         if (player != null && level != null) {
            BlockState state = level.getBlockState(this.target);
            if (state.isAir()) {
               ctx.interaction.stopBreaking();
               this.breaking = false;
               return TaskResult.SUCCESS;
            } else if (!this.target.closerThan(player.blockPosition(), (double)ctx.config.reachDistance)) {
               ctx.interaction.stopBreaking();
               this.breaking = false;
               return TaskResult.RUNNING;
            } else {
               ctx.rotation.lookAt(player.getEyePosition(), Vec3.atCenterOf(this.target));
               if (!this.breaking) {
                  ctx.interaction.startBreaking(this.target);
                  this.breaking = true;
               } else {
                  ctx.interaction.continueBreaking(this.target);
               }

               return TaskResult.RUNNING;
            }
         } else {
            return TaskResult.FAILURE;
         }
      }
   }
}
