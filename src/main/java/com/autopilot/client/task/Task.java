package com.autopilot.client.task;

import com.autopilot.client.core.AutopilotContext;

public interface Task {
   TaskResult tick(AutopilotContext var1);

   default String describe() {
      return this.getClass().getSimpleName();
   }

   default boolean isInterruptible() {
      return true;
   }
}
