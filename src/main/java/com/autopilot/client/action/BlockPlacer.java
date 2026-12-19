package com.autopilot.client.action;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class BlockPlacer {
   private static final Direction[] DIRECTIONS = Direction.values();

   private BlockPlacer() {
   }

   public static boolean isPlaceable(ItemStack stack) {
      return stack != null && !stack.isEmpty() && stack.getItem() instanceof BlockItem;
   }

   public static BlockHitResult findPlacementFace(ClientLevel level, BlockPos target) {
      if (level == null) {
         return null;
      } else {
         for (Direction d : DIRECTIONS) {
            BlockPos against = target.relative(d);
            BlockState state = level.getBlockState(against);
            if (!state.isAir() && state.canOcclude()) {
               Direction clickDir = d.getOpposite();
               Vec3 a = Vec3.atCenterOf(against);
               Vec3 b = Vec3.atCenterOf(target);
               Vec3 location = new Vec3((a.x + b.x) * 0.5, (a.y + b.y) * 0.5, (a.z + b.z) * 0.5);
               return new BlockHitResult(location, clickDir, against, false);
            }
         }

         return null;
      }
   }
}
