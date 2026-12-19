package com.autopilot.client.control;

import com.autopilot.client.mixin.ClientInputAccessor;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public final class MovementController {
   private float forward;
   private float left;
   private boolean jump;
   private boolean sneak;
   private boolean sprint;
   private boolean active;
   private double lastTargetX;
   private double lastTargetZ;
   private float lastReferenceYaw;

   public void reset() {
      this.active = false;
      this.forward = 0.0F;
      this.left = 0.0F;
      this.jump = false;
      this.sneak = false;
      this.sprint = false;
   }

   public void moveToward(Vec3 target, LocalPlayer player, float speed, float referenceYaw) {
      Vec3 from = player.position();
      double dx = target.x - from.x;
      double dz = target.z - from.z;
      double horiz = Math.sqrt(dx * dx + dz * dz);
      if (horiz < 0.001) {
         this.reset();
      } else {
         double nx = dx / horiz;
         double nz = dz / horiz;
         float yawRad = (float)Math.toRadians((double)referenceYaw);
         float sinY = (float)Math.sin((double)yawRad);
         float cosY = (float)Math.cos((double)yawRad);
         this.lastTargetX = target.x;
         this.lastTargetZ = target.z;
         this.lastReferenceYaw = referenceYaw;
         float fwd = (float)(-nx * (double)sinY + nz * (double)cosY);
         float strafe = (float)(nx * (double)cosY + nz * (double)sinY);
         this.forward = clamp(fwd * speed);
         this.left = clamp(strafe * speed);
         this.active = true;
      }
   }

   public void setLocalMovement(float forward, float left, boolean jump, boolean sprint, boolean sneak) {
      this.forward = clamp(forward);
      this.left = clamp(left);
      this.jump = jump;
      this.sprint = sprint;
      this.sneak = sneak;
      this.active = true;
   }

   public void jump() {
      this.jump = true;
   }

   public void setSprint(boolean sprint) {
      this.sprint = sprint;
   }

   public boolean hasIntent() {
      return this.active && (Math.abs(this.forward) > 0.05F || Math.abs(this.left) > 0.05F);
   }

   public boolean jumpRequested() {
      return this.active && this.jump;
   }

   public float forward() {
      return this.forward;
   }

   public float left() {
      return this.left;
   }

   public double lastTargetX() {
      return this.lastTargetX;
   }

   public double lastTargetZ() {
      return this.lastTargetZ;
   }

   public float lastReferenceYaw() {
      return this.lastReferenceYaw;
   }

   public void apply(LocalPlayer player) {
      ClientInput input = player.input;
      if (input != null) {
         boolean fwd = this.active && this.forward > 0.05F;
         boolean back = this.active && this.forward < -0.05F;
         boolean lft = this.active && this.left > 0.05F;
         boolean rgt = this.active && this.left < -0.05F;
         input.keyPresses = new Input(fwd, back, lft, rgt, this.active && this.jump, this.active && this.sneak, this.active && this.sprint);
         Vec2 mv = this.active ? new Vec2(this.left, this.forward) : Vec2.ZERO;
         if (mv.lengthSquared() > 1.0F) {
            mv = mv.normalized();
         }

         ((ClientInputAccessor)input).setMoveVector(mv);
      }
   }

   private static float clamp(float v) {
      return Math.max(-1.0F, Math.min(1.0F, v));
   }
}
