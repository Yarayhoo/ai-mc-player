package com.autopilot.client.safety;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 建筑与破坏白名单/保护登记：
 * - 默认保护「功能性/贵重方块」（容器、工作台、附魔台、铁砧、信标等），避免误拆玩家建筑。
 * - mod 自己放置的方块会被登记为「受保护」，避免后续 AI 误拆自己搭的建筑。
 */
public final class ProtectedBlocks {
    private final Set<BlockPos> owned = new HashSet<>();

    /** 记录 mod 自己放置的方块（受保护）。 */
    public void markOwned(BlockPos pos) {
        this.owned.add(pos.immutable());
    }

    public boolean isOwned(BlockPos pos) {
        return this.owned.contains(pos);
    }

    public void clear() {
        this.owned.clear();
    }

    /** 是否默认受保护（功能性方块，可能是玩家建筑的一部分）。 */
    public static boolean isProtectedByDefault(BlockState state) {
        if (state == null) {
            return false;
        }
        if (state.hasBlockEntity()) {
            return true; // 箱子、床、熔炉、告示牌等功能性方块
        }
        Block b = state.getBlock();
        return b == Blocks.CRAFTING_TABLE
            || b == Blocks.ENCHANTING_TABLE
            || b == Blocks.ANVIL
            || b == Blocks.CHIPPED_ANVIL
            || b == Blocks.DAMAGED_ANVIL
            || b == Blocks.BEACON;
    }
}
