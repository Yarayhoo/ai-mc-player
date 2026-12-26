package com.autopilot.client.control;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

public final class StuckRecovery {
   private static final int ENTER_STUCK_TICKS = 25;
   private static final double STUCK_STEP = 0.06;
   private static final double ESCAPE_STEP = 0.1;
   private static final int JUMP_DURATION = 25;
   private static final int REPATH_DURATION = 5;
   private static final int DETOUR_DURATION = 50;
   private static final double DETOUR_OFFSET = 2.5;
   private StuckRecovery.Phase phase = StuckRecovery.Phase.NONE;
   private int phaseTicks;
   private int stuckTicks;
   private Vec3 refPos;
   private boolean repathRequested;
   private boolean triedBothSides;
   private int detourSide = 1;
   private Vec3 detourTarget;
   private String pendingAnnouncement;

   public boolean tick(LocalPlayer p, boolean wantsMove) {
      Vec3 pos = p.position();
      double step = 0.0;
      if (this.refPos != null) {
         double dx = pos.x - this.refPos.x;
         double dz = pos.z - this.refPos.z;
         step = Math.sqrt(dx * dx + dz * dz);
      }

      this.refPos = pos;
      switch (this.phase) {
         case NONE:
            if (wantsMove && step < 0.06) {
               this.stuckTicks++;
            } else {
               this.stuckTicks = 0;
            }

            if (this.stuckTicks >= 25) {
               this.enter(StuckRecovery.Phase.JUMPING, "移动受阻，尝试跳跃脱困");
            }
            break;
         case JUMPING:
            this.phaseTicks++;
            if (step > 0.1) {
               this.backToNone();
            } else if (this.phaseTicks >= 25) {
               this.repathRequested = true;
               this.enter(StuckRecovery.Phase.REPATH, "跳跃无效，强制重新寻路");
            }
            break;
         case REPATH:
            this.phaseTicks++;
            if (step > 0.1) {
               this.backToNone();
            } else if (this.phaseTicks >= 5) {
               this.triedBothSides = false;
               this.enter(StuckRecovery.Phase.DETOUR, "重寻路后仍受阻，横向绕行（" + (this.detourSide > 0 ? "左" : "右") + "侧）");
            }
            break;
         case DETOUR:
            this.phaseTicks++;
            if (step > 0.1) {
               this.backToNone();
            } else if (this.phaseTicks >= 50) {
               if (this.triedBothSides) {
                  this.enter(StuckRecovery.Phase.GIVE_UP, "两侧绕行均失败，放弃任务");
               } else {
                  this.triedBothSides = true;
                  this.detourSide = -this.detourSide;
                  this.detourTarget = null;
                  this.phaseTicks = 0;
                  this.pendingAnnouncement = "[AutoPilot] 恢复：换" + (this.detourSide > 0 ? "左" : "右") + "侧继续绕行";
               }
            }
            break;
         case GIVE_UP:
            return true;
      }

      return false;
   }

   public void applyRecovery(LocalPlayer p, Vec3 moveTarget, MovementController mv, RotationController rot) {
      switch (this.phase) {
         case JUMPING:
            mv.jump();
            break;
         case DETOUR:
            if (this.detourTarget == null) {
               this.detourTarget = this.computeDetourTarget(p, moveTarget);
            }

            rot.lookAtHorizontal(p.getEyePosition(), this.detourTarget);
            mv.moveToward(this.detourTarget, p, 1.0F, rot.previewYaw(p));
            mv.setSprint(false);
            mv.jump();
      }
   }

   private Vec3 computeDetourTarget(LocalPlayer p, Vec3 moveTarget) {
      Vec3 pos = p.position();
      double dx = moveTarget.x - pos.x;
      double dz = moveTarget.z - pos.z;
      double horiz = Math.sqrt(dx * dx + dz * dz);
      if (horiz < 0.001) {
         return pos.add((double)this.detourSide * 2.5, 0.0, 0.0);
      } else {
         double nx = dx / horiz;
         double nz = dz / horiz;
         double px = -nz * (double)this.detourSide * 2.5;
         double pz = nx * (double)this.detourSide * 2.5;
         return new Vec3(pos.x + nx * 1.5 + px, pos.y, pos.z + nz * 1.5 + pz);
      }
   }

   public boolean consumeRepathFlag() {
      if (this.repathRequested) {
         this.repathRequested = false;
         return true;
      } else {
         return false;
      }
   }

   public boolean shouldGiveUp() {
      return this.phase == StuckRecovery.Phase.GIVE_UP;
   }

   public StuckRecovery.Phase phase() {
      return this.phase;
   }

   /** 当前绕行方向（+1 右 / -1 左），供学习系统（多臂老虎机）反哺。 */
   public int detourSide() {
      return this.detourSide;
   }

   public String pollAnnouncement() {
      String msg = this.pendingAnnouncement;
      this.pendingAnnouncement = null;
      return msg;
   }

   public void reset() {
      this.phase = StuckRecovery.Phase.NONE;
      this.phaseTicks = 0;
      this.stuckTicks = 0;
      this.refPos = null;
      this.repathRequested = false;
      this.triedBothSides = false;
      this.detourSide = 1;
      this.detourTarget = null;
      this.pendingAnnouncement = null;
   }

   private void enter(StuckRecovery.Phase ph, String announcement) {
      this.phase = ph;
      this.phaseTicks = 0;
      this.detourTarget = null;
      if (announcement != null) {
         this.pendingAnnouncement = "[AutoPilot] 恢复：" + announcement;
      }
   }

   private void backToNone() {
      this.phase = StuckRecovery.Phase.NONE;
      this.phaseTicks = 0;
      this.stuckTicks = 0;
      this.detourTarget = null;
      this.triedBothSides = false;
      this.detourSide = 1;
   }

   public static enum Phase {
      NONE,
      JUMPING,
      REPATH,
      DETOUR,
      GIVE_UP;
   }
}
