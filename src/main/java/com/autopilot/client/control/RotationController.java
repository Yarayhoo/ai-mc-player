package com.autopilot.client.control;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

public final class RotationController {
   private static final float ROTATION_SPEED = 20.0F;
   private boolean active;
   private float targetYaw;
   private float targetPitch;

   public void reset() {
      this.active = false;
   }

   public void setRotation(float yaw, float pitch) {
      this.active = true;
      this.targetYaw = normalizeYaw(yaw);
      this.targetPitch = clampPitch(pitch);
   }

   public void lookAt(Vec3 from, Vec3 to) {
      double dx = to.x - from.x;
      double dy = to.y - from.y;
      double dz = to.z - from.z;
      double horiz = Math.sqrt(dx * dx + dz * dz);
      float yaw = (float)Math.toDegrees(Math.atan2(-dx, dz));
      float pitch = (float)Math.toDegrees(Math.atan2(-dy, horiz));
      this.setRotation(yaw, pitch);
   }

   public void lookAtHorizontal(Vec3 from, Vec3 to) {
      double dx = to.x - from.x;
      double dz = to.z - from.z;
      double horiz = Math.sqrt(dx * dx + dz * dz);
      if (!(horiz < 1.0E-4)) {
         float yaw = (float)Math.toDegrees(Math.atan2(-dx, dz));
         this.setRotation(yaw, 0.0F);
      }
   }

   public void apply(LocalPlayer player) {
      if (this.active) {
         float newYaw = approachAngle(player.getYRot(), this.targetYaw, 20.0F);
         float newPitch = approach(player.getXRot(), this.targetPitch, 20.0F);
         player.setYRot(newYaw);
         player.setYHeadRot(newYaw);
         player.setXRot(newPitch);
      }
   }

   public float previewYaw(LocalPlayer player) {
      return !this.active ? player.getYRot() : approachAngle(player.getYRot(), this.targetYaw, 20.0F);
   }

   public float targetYaw() {
      return this.targetYaw;
   }

   public boolean isActive() {
      return this.active;
   }

   private static float approach(float current, float target, float maxDelta) {
      float diff = target - current;
      if (diff > maxDelta) {
         return current + maxDelta;
      } else {
         return diff < -maxDelta ? current - maxDelta : target;
      }
   }

   private static float approachAngle(float current, float target, float maxDelta) {
      float diff = wrapDegrees(target - current);
      if (diff > maxDelta) {
         return current + maxDelta;
      } else {
         return diff < -maxDelta ? current - maxDelta : current + diff;
      }
   }

   private static float normalizeYaw(float yaw) {
      float y = yaw % 360.0F;
      if (y < 0.0F) {
         y += 360.0F;
      }

      return y;
   }

   private static float wrapDegrees(float delta) {
      float d = delta % 360.0F;
      if (d > 180.0F) {
         d -= 360.0F;
      } else if (d < -180.0F) {
         d += 360.0F;
      }

      return d;
   }

   private static float clampPitch(float pitch) {
      return Math.max(-90.0F, Math.min(90.0F, pitch));
   }
}
