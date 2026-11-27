/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.nav;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;

import java.util.HashMap;
import java.util.Map;

/**
 * 基于 MC 1.21.1 {@link ServerWorld} 方块真实碰撞箱的 {@link NavWorld} 实现。
 *
 * <p>单次搜索生命周期内缓存位置分类与顶面高度，避免 A* 展开几千节点时反复查 Chunk 阻塞主线程。
 */
public final class ServerNavWorld implements NavWorld {

    private final ServerWorld world;
    private final Map<Long, Integer> typeCache = new HashMap<>(4096);
    private final Map<Long, Double> topCache = new HashMap<>(4096);

    public ServerNavWorld(ServerWorld world) {
        this.world = world;
    }

    @Override
    public int minY() {
        return world.getBottomY();
    }

    @Override
    public int maxY() {
        return world.getTopY();
    }

    @Override
    public boolean isLoaded(int x, int y, int z) {
        if (y < world.getBottomY() || y >= world.getTopY()) return false;
        return world.isChunkLoaded(x >> 4, z >> 4);
    }

    @Override
    public int cellType(int x, int y, int z) {
        long k = BlockPos.asLong(x, y, z);
        Integer cached = typeCache.get(k);
        if (cached != null) return cached;

        if (!isLoaded(x, y, z)) {
            typeCache.put(k, CELL_SOLID);
            topCache.put(k, 1.0);
            return CELL_SOLID;
        }
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = world.getBlockState(pos);
        int kind = classify(state, pos);
        typeCache.put(k, kind);
        return kind;
    }

    private int classify(BlockState state, BlockPos pos) {
        if (state.isAir()) {
            topCache.put(pos.asLong(), 0.0);
            return CELL_PASSABLE;
        }
        if (state.getFluidState().isIn(FluidTags.LAVA)
                || state.isOf(Blocks.LAVA)
                || state.isOf(Blocks.LAVA_CAULDRON)
                || state.isOf(Blocks.FIRE)
                || state.isOf(Blocks.SOUL_FIRE)
                || state.isOf(Blocks.MAGMA_BLOCK)
                || state.isOf(Blocks.CACTUS)
                || state.isOf(Blocks.SWEET_BERRY_BUSH)
                || state.isOf(Blocks.CAMPFIRE)
                || state.isOf(Blocks.SOUL_CAMPFIRE)) {
            topCache.put(pos.asLong(), 1.0);
            return CELL_HAZARD;
        }
        if (state.getFluidState().isIn(FluidTags.WATER) || state.isOf(Blocks.WATER)) {
            topCache.put(pos.asLong(), 0.0);
            return CELL_WATER;
        }
        if (state.isIn(BlockTags.CLIMBABLE)) {
            topCache.put(pos.asLong(), 0.0);
            return CELL_CLIMBABLE;
        }
        if (state.getBlock() instanceof DoorBlock && state.isIn(BlockTags.WOODEN_DOORS)) {
            boolean open = Boolean.TRUE.equals(state.get(DoorBlock.OPEN));
            topCache.put(pos.asLong(), 0.0);
            return open ? CELL_PASSABLE : CELL_DOOR_CLOSED;
        }
        if (state.getBlock() instanceof FenceGateBlock) {
            boolean open = Boolean.TRUE.equals(state.get(FenceGateBlock.OPEN));
            topCache.put(pos.asLong(), 0.0);
            return open ? CELL_PASSABLE : CELL_DOOR_CLOSED;
        }
        if (state.isIn(BlockTags.LEAVES)) {
            topCache.put(pos.asLong(), 1.0);
            return CELL_SOFT_BLOCKING;
        }

        VoxelShape shape = state.getCollisionShape(world, pos);
        if (shape.isEmpty()) {
            topCache.put(pos.asLong(), 0.0);
            return state.isIn(BlockTags.REPLACEABLE) ? CELL_PASSABLE : CELL_PASSABLE;
        }
        double maxY = shape.getMax(Direction.Axis.Y);
        topCache.put(pos.asLong(), maxY);
        return CELL_SOLID;
    }

    private double shapeTop(int x, int y, int z) {
        long k = BlockPos.asLong(x, y, z);
        Double cached = topCache.get(k);
        if (cached != null) return cached;
        cellType(x, y, z);
        Double after = topCache.get(k);
        return after == null ? 0.0 : after;
    }

    @Override
    public double floorHeight(int x, int y, int z) {
        if (!isLoaded(x, y, z)) return Double.NaN;
        int at = cellType(x, y, z);
        if (at == CELL_HAZARD || at == CELL_WATER || at == CELL_CLIMBABLE) return Double.NaN;

        // 1. 当前格内如果有低矮半砖/地毯/雪片 (0 < maxY <= 0.65)，脚可直接踩在它上面
        if (at == CELL_SOLID) {
            double topHere = shapeTop(x, y, z);
            if (topHere > 0.05 && topHere <= 0.65) {
                return y + topHere;
            }
            return Double.NaN; // 整格或太高的实体块占据了站立脚位
        }

        // 2. 当前格空/门可过，检查脚下 y-1 是否可承重
        if (!isLoaded(x, y - 1, z)) return Double.NaN;
        int below = cellType(x, y - 1, z);
        if (below == CELL_SOLID || below == CELL_SOFT_BLOCKING) {
            double topBelow = shapeTop(x, y - 1, z);
            if (topBelow > 0.05) {
                return (y - 1) + topBelow;
            }
        }
        return Double.NaN;
    }

    @Override
    public boolean hasClearance(int x, double feetY, int z, boolean allowDoors, boolean allowBreakSoft) {
        int footBlockY = (int) Math.floor(feetY + 0.05);
        int headBlockY = (int) Math.floor(feetY + 1.75);
        for (int cy = footBlockY; cy <= headBlockY; cy++) {
            if (!isLoaded(x, cy, z)) return false;
            int c = cellType(x, cy, z);
            if (c == CELL_HAZARD) return false;
            if (c == CELL_DOOR_CLOSED) {
                if (!allowDoors) return false;
                continue;
            }
            if (c == CELL_SOFT_BLOCKING) {
                if (!allowBreakSoft) return false;
                continue;
            }
            if (c == CELL_SOLID) {
                // 如果恰好是当前脚下踩着的矮半砖（cy == footBlockY 且顶面 <= feetY + 0.06），不算阻挡
                double top = shapeTop(x, cy, z);
                if (cy + top <= feetY + 0.06) continue;
                return false;
            }
        }
        return true;
    }
}
