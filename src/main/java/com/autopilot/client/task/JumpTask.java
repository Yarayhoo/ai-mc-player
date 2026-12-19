package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

public final class JumpTask implements Task {
   private int remaining;

   public JumpTask(int ticks) {
      this.remaining = Math.max(1, ticks);
   }

   @Override
   public TaskResult tick(AutopilotContext ctx) {
      ctx.movement.jump();
      this.remaining--;
      return this.remaining <= 0 ? TaskResult.SUCCESS : TaskResult.RUNNING;
   }

   @Override
   public String describe() {
      return "Jump(" + this.remaining + ")";
   }
}
