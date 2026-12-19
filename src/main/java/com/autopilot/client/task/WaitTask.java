package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

public final class WaitTask implements Task {
   private int remaining;

   public WaitTask(int ticks) {
      this.remaining = Math.max(0, ticks);
   }

   @Override
   public TaskResult tick(AutopilotContext ctx) {
      this.remaining--;
      return this.remaining <= 0 ? TaskResult.SUCCESS : TaskResult.RUNNING;
   }

   @Override
   public String describe() {
      return "Wait(" + this.remaining + " ticks)";
   }
}
