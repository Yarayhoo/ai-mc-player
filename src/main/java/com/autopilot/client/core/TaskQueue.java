package com.autopilot.client.core;

import com.autopilot.client.task.Task;
import java.util.ArrayDeque;
import java.util.Deque;

public final class TaskQueue {
   private final Deque<Task> pending = new ArrayDeque<>();
   private Task current;

   public void enqueue(Task task) {
      this.pending.addLast(task);
   }

   public void enqueueFirst(Task task) {
      this.pending.addFirst(task);
   }

   public void clear() {
      this.pending.clear();
      this.current = null;
   }

   public Task current() {
      return this.current;
   }

   public boolean hasWork() {
      return this.current != null || !this.pending.isEmpty();
   }

   public int pendingCount() {
      return this.pending.size();
   }

   public Task advance() {
      if (this.current == null && !this.pending.isEmpty()) {
         this.current = this.pending.pollFirst();
      }

      return this.current;
   }

   public void finishCurrent() {
      this.current = null;
   }
}
