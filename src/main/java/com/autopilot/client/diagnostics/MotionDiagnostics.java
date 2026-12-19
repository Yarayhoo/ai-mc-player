package com.autopilot.client.diagnostics;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Locale;
import net.minecraft.client.player.LocalPlayer;

public final class MotionDiagnostics {
   private static final int WINDOW = 30;
   private static final long REPORT_COOLDOWN_MS = 5000L;
   private static final int SWING_REVERSAL_THRESHOLD = 6;
   private static final float SWING_MIN_DEG = 3.0F;
   private static final float SWING_SIGNIFICANT_DEG = 20.0F;
   private static final double SPIN_MAX_DISPLACEMENT = 0.5;
   private static final float SPIN_MIN_TOTAL_DEG = 200.0F;
   private static final double STUCK_MAX_DISPLACEMENT = 0.4;
   private static final double JUMP_NO_PROGRESS_DY = 0.15;
   private static final double FALL_DY = 4.0;
   private final Deque<Float> yaws = new ArrayDeque<>();
   private final Deque<Double> xs = new ArrayDeque<>();
   private final Deque<Double> ys = new ArrayDeque<>();
   private final Deque<Double> zs = new ArrayDeque<>();
   private final Deque<Boolean> intents = new ArrayDeque<>();
   private final Deque<Boolean> jumps = new ArrayDeque<>();
   private long lastReportAt;
   private String lastReportType;

   public void reset() {
      this.yaws.clear();
      this.xs.clear();
      this.ys.clear();
      this.zs.clear();
      this.intents.clear();
      this.jumps.clear();
      this.lastReportAt = 0L;
      this.lastReportType = null;
   }

   public void sample(LocalPlayer player, boolean movingIntent, boolean jumpIntent) {
      this.yaws.addLast(player.getYRot());
      this.xs.addLast(player.getX());
      this.ys.addLast(player.getY());
      this.zs.addLast(player.getZ());
      this.intents.addLast(movingIntent);
      this.jumps.addLast(jumpIntent);

      while (this.yaws.size() > 30) {
         this.yaws.removeFirst();
         this.xs.removeFirst();
         this.ys.removeFirst();
         this.zs.removeFirst();
         this.intents.removeFirst();
         this.jumps.removeFirst();
      }
   }

   public String check(LocalPlayer player, String taskDesc) {
      if (this.yaws.size() < 30) {
         return null;
      } else {
         long now = System.currentTimeMillis();
         if (now - this.lastReportAt < 5000L) {
            return null;
         } else {
            int reversals = this.countReversals();
            if (reversals >= 6 && this.hasSignificantSwing()) {
               String detail = "朝向在 30 tick 内反转 " + reversals + " 次，摆动幅度约 ±" + String.format("%.1f", this.swingAmplitude()) + "°";
               return this.buildReport("视角左右摆动", player, taskDesc, detail);
            } else {
               double disp = this.displacement();
               float totalYaw = wrapDegrees(this.yaws.peekLast() - this.yaws.peekFirst());
               if (disp < 0.5 && Math.abs(totalYaw) > 200.0F) {
                  String detail = "位移仅 " + String.format("%.2f", disp) + " 格，但朝向累计旋转 " + String.format("%.1f", totalYaw) + "°";
                  return this.buildReport("原地打转", player, taskDesc, detail);
               } else if (this.mostlyIntent() && disp < 0.4) {
                  int rev = this.countReversals();
                  String extra = rev >= 4 ? "，并伴随视角抖动（反转 " + rev + " 次）" : "";
                  String detail = "有移动意图但 30 tick 内位移仅 " + String.format("%.2f", disp) + " 格，疑似被障碍物卡住" + extra;
                  return this.buildReport("移动卡住", player, taskDesc, detail);
               } else {
                  double dy = this.ys.peekLast() - this.ys.peekFirst();
                  if (this.mostlyJumping() && Math.abs(dy) < 0.15) {
                     String detail = "窗口内 " + Math.round(this.jumpFraction() * 100.0F) + "% tick 在跳跃，但垂直位移仅 " + String.format("%.2f", dy) + " 格，疑似跳不出坑或头顶有方块";
                     return this.buildReport("跳跃无效", player, taskDesc, detail);
                  } else if (dy < -4.0 && !this.mostlyIntent()) {
                     String detail = "30 tick 内垂直下落 " + String.format("%.2f", -dy) + " 格且无移动意图，疑似坠入洞穴或虚空";
                     return this.buildReport("持续下坠", player, taskDesc, detail);
                  } else {
                     return null;
                  }
               }
            }
         }
      }
   }

   private String buildReport(String type, LocalPlayer player, String taskDesc, String detail) {
      this.lastReportAt = System.currentTimeMillis();
      this.lastReportType = type;
      return "[AutoPilot 诊断] 检测到「"
         + type
         + "」\n  任务: "
         + taskDesc
         + "\n  位置: ("
         + f1(player.getX())
         + ", "
         + f1(player.getY())
         + ", "
         + f1(player.getZ())
         + ")\n  朝向: yaw="
         + f1((double)player.getYRot())
         + " pitch="
         + f1((double)player.getXRot())
         + "\n  症状: "
         + detail
         + "\n  最近朝向序列: "
         + this.recentYawString();
   }

   private int countReversals() {
      int reversals = 0;
      float prevSign = 0.0F;
      Iterator<Float> it = this.yaws.iterator();
      if (!it.hasNext()) {
         return 0;
      } else {
         float prev = it.next();

         while (it.hasNext()) {
            float cur = it.next();
            float delta = wrapDegrees(cur - prev);
            if (Math.abs(delta) > 3.0F) {
               float sign = Math.signum(delta);
               if (prevSign != 0.0F && sign != prevSign) {
                  reversals++;
               }

               prevSign = sign;
            }

            prev = cur;
         }

         return reversals;
      }
   }

   private boolean hasSignificantSwing() {
      float maxAbs = 0.0F;
      Iterator<Float> it = this.yaws.iterator();
      if (!it.hasNext()) {
         return false;
      } else {
         float prev = it.next();

         while (it.hasNext()) {
            float cur = it.next();
            float delta = Math.abs(wrapDegrees(cur - prev));
            if (delta > maxAbs) {
               maxAbs = delta;
            }

            prev = cur;
         }

         return maxAbs > 20.0F;
      }
   }

   private float swingAmplitude() {
      float sum = 0.0F;

      for (float y : this.yaws) {
         sum += y;
      }

      float mean = sum / (float)this.yaws.size();
      float maxDev = 0.0F;

      for (float y : this.yaws) {
         float dev = Math.abs(wrapDegrees(y - mean));
         if (dev > maxDev) {
            maxDev = dev;
         }
      }

      return maxDev;
   }

   private double displacement() {
      double dx = this.xs.peekLast() - this.xs.peekFirst();
      double dz = this.zs.peekLast() - this.zs.peekFirst();
      return Math.sqrt(dx * dx + dz * dz);
   }

   private boolean mostlyIntent() {
      return (double)this.fraction(this.intents) >= 0.7;
   }

   private boolean mostlyJumping() {
      return (double)this.fraction(this.jumps) >= 0.5;
   }

   private float jumpFraction() {
      return this.fraction(this.jumps);
   }

   private float fraction(Deque<Boolean> deque) {
      int count = 0;

      for (boolean b : deque) {
         if (b) {
            count++;
         }
      }

      return (float)count / (float)Math.max(1, deque.size());
   }

   private String recentYawString() {
      StringBuilder sb = new StringBuilder();
      int shown = 0;
      int skip = Math.max(1, this.yaws.size() / 10);
      int i = 0;

      for (float y : this.yaws) {
         if (i % skip == 0) {
            if (shown > 0) {
               sb.append(" → ");
            }

            sb.append(Math.round(normalizeYaw(y)));
            shown++;
         }

         i++;
      }

      return sb.toString();
   }

   public String lastReportType() {
      return this.lastReportType;
   }

   public String snapshot(LocalPlayer player, String taskDesc, boolean movingIntent) {
      if (this.yaws.isEmpty()) {
         return "[AutoPilot 诊断] 暂无采样数据（需先开启 AutoPilot 运行片刻）";
      } else {
         int reversals = this.countReversals();
         double disp = this.displacement();
         double dy = this.ys.isEmpty() ? 0.0 : this.ys.peekLast() - this.ys.peekFirst();
         float totalYaw = wrapDegrees(this.yaws.peekLast() - this.yaws.peekFirst());
         return "[AutoPilot 诊断] 当前状态\n  任务: "
            + taskDesc
            + "\n  位置: ("
            + f1(player.getX())
            + ", "
            + f1(player.getY())
            + ", "
            + f1(player.getZ())
            + ")\n  朝向: yaw="
            + f1((double)player.getYRot())
            + " pitch="
            + f1((double)player.getXRot())
            + "\n  移动意图: "
            + (movingIntent ? "是" : "否")
            + "，跳跃占比: "
            + Math.round(this.jumpFraction() * 100.0F)
            + "%\n  近 "
            + this.yaws.size()
            + " tick: 水平位移 "
            + String.format("%.2f", disp)
            + " 格, 垂直位移 "
            + String.format("%.2f", dy)
            + " 格, 朝向累计变化 "
            + String.format("%.1f", totalYaw)
            + "°, 反转 "
            + reversals
            + " 次\n  最近朝向序列: "
            + this.recentYawString();
      }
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

   private static float normalizeYaw(float yaw) {
      float y = yaw % 360.0F;
      if (y < 0.0F) {
         y += 360.0F;
      }

      return y;
   }

   private static String f1(double v) {
      return String.format(Locale.ROOT, "%.1f", v);
   }
}
