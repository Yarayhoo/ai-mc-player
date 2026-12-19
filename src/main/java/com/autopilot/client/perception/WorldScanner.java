package com.autopilot.client.perception;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class WorldScanner {
   private final Minecraft mc;

   public WorldScanner(Minecraft mc) {
      this.mc = mc;
   }

   private ClientLevel level() {
      return this.mc.level;
   }

   public List<BlockPos> scanBlocks(BlockPos center, int radius, Predicate<BlockState> predicate) {
      ArrayList<BlockPos> result = new ArrayList<>();
      ClientLevel lvl = this.level();
      if (lvl == null) {
         return result;
      } else {
         BlockPos min = center.offset(-radius, -radius, -radius);
         BlockPos max = center.offset(radius, radius, radius);

         for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (predicate.test(lvl.getBlockState(pos))) {
               result.add(pos.immutable());
            }
         }

         return result;
      }
   }

   public Optional<BlockPos> nearestBlock(BlockPos center, int radius, Predicate<BlockState> predicate) {
      ClientLevel lvl = this.level();
      if (lvl == null) {
         return Optional.empty();
      } else {
         BlockPos best = null;
         double bestDist = Double.MAX_VALUE;
         BlockPos min = center.offset(-radius, -radius, -radius);
         BlockPos max = center.offset(radius, radius, radius);

         for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            double d;
            if (predicate.test(lvl.getBlockState(pos)) && (d = pos.distSqr(center)) < bestDist) {
               bestDist = d;
               best = pos.immutable();
            }
         }

         return Optional.ofNullable(best);
      }
   }

   public List<Entity> scanEntities(BlockPos center, double radius, Predicate<Entity> predicate) {
      ArrayList<Entity> result = new ArrayList<>();
      ClientLevel lvl = this.level();
      if (lvl == null) {
         return result;
      } else {
         Vec3 c = Vec3.atCenterOf(center);
         double r2 = radius * radius;

         for (Entity e : lvl.entitiesForRendering()) {
            if (predicate.test(e) && e.position().distanceToSqr(c) <= r2) {
               result.add(e);
            }
         }

         return result;
      }
   }
}
