/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.nav;

import cn.shabaoai.companion.ai.AgentLogger;
import cn.shabaoai.companion.entity.CompanionEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * 3D Weighted A* 实体物理驱动器（VoxelPathDriver）。
 *
 * <p>在服务端主线程每个 tick 驱动处于 A* 航行中的 {@link CompanionEntity}：
 * 自动开关门、沿梯子/藤蔓垂直攀爬、助跑跳越 1~2 格沟、在允许搭桥模式免费放置临时木板桥、
 * 超距按段无缝重搜突破原版 48 格限制。
 */
public final class VoxelPathDriver {

    private static final int MAX_SEGMENTS = 10;
    private static final int STEP_STALL_TICKS = 45; // 2.25s 单路标未推进则局部重算
    private static final int MAX_REPLANS = 3;

    private static final class ActiveRoute {
        final ServerWorld world;
        final UUID ownerUuid;
        final BlockPos goal;
        final NavOptions options;
        final BooleanSupplier stillValid;
        final CompletableFuture<String> future;
        final long startMs = System.currentTimeMillis();

        List<VoxelAStar.NavStep> steps;
        int idx;
        boolean currentPartial;
        int segmentsUsed;
        int replansLeft = MAX_REPLANS;
        int bridgesPlaced = 0;
        int stallTicks = 0;
        double lastDistToStepSq = Double.MAX_VALUE;
        boolean editAppliedForStep = false;
        BlockPos doorToClose = null;

        ActiveRoute(ServerWorld world, UUID ownerUuid, BlockPos goal, NavOptions options,
                    BooleanSupplier stillValid, CompletableFuture<String> future,
                    VoxelAStar.SearchResult initial) {
            this.world = world;
            this.ownerUuid = ownerUuid;
            this.goal = goal;
            this.options = options;
            this.stillValid = stillValid;
            this.future = future;
            this.steps = initial.steps;
            this.idx = 0;
            this.currentPartial = initial.partial;
            this.segmentsUsed = 1;
        }
    }

    private static final Map<UUID, ActiveRoute> ACTIVE = new ConcurrentHashMap<>();

    private VoxelPathDriver() {}

    public static boolean isActive(CompanionEntity companion) {
        return companion != null && ACTIVE.containsKey(companion.getUuid());
    }

    public static void cancelForOwner(UUID ownerUuid) {
        if (ownerUuid == null) return;
        for (var it = ACTIVE.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            ActiveRoute r = e.getValue();
            if (ownerUuid.equals(r.ownerUuid)) {
                it.remove();
                var ent = r.world.getEntity(e.getKey());
                if (ent instanceof CompanionEntity c) {
                    c.getNavigation().stop();
                }
                if (!r.future.isDone()) {
                    r.future.complete("（伴侣状态变更，寻路已停止）");
                }
            }
        }
    }

    public static void cancel(CompanionEntity companion, String reason) {
        if (companion == null) return;
        ActiveRoute route = ACTIVE.remove(companion.getUuid());
        if (route != null && !route.future.isDone()) {
            companion.getNavigation().stop();
            route.future.complete(reason == null ? "（已急停，walk 停止）" : reason);
        }
    }

    /**
     * 发起一次 A* 导航（须在服务端主线程调用，或由调用方保证回主线程）。
     */
    public static CompletableFuture<String> walkTo(ServerWorld world,
                                                   CompanionEntity companion,
                                                   BlockPos target,
                                                   NavOptions options,
                                                   BooleanSupplier stillValid) {
        if (world == null || companion == null || companion.isRemoved() || target == null) {
            return CompletableFuture.completedFuture("寻路失败：目标或实体无效。");
        }
        // 取消同类已有路径
        cancel(companion, "（已有新寻路目标，覆盖旧路径）");

        BlockPos start = companion.getBlockPos();
        if (start.getSquaredDistance(target) <= options.arrivalRadiusSq + 1 && Math.abs(start.getY() - target.getY()) <= 1) {
            return CompletableFuture.completedFuture("已到 " + target.getX() + "," + target.getY() + "," + target.getZ() + "。");
        }

        VoxelAStar.SearchResult first = VoxelAStar.plan(
                new ServerNavWorld(world),
                start.getX(), start.getY(), start.getZ(),
                target.getX(), target.getY(), target.getZ(),
                options);

        if (!first.found || first.steps.isEmpty()) {
            return CompletableFuture.completedFuture("寻路失败：找不到通往 "
                    + target.getX() + "," + target.getY() + "," + target.getZ()
                    + " 的路径（" + first.failureReason + "，展开节点=" + first.expandedNodes + "）。");
        }

        AgentLogger.logInfo("VoxelAStar 规划成功: 从 " + start.toShortString() + " -> " + target.toShortString()
                + " 步数=" + first.steps.size() + " partial=" + first.partial + " 展开=" + first.expandedNodes);

        CompletableFuture<String> future = new CompletableFuture<>();
        ActiveRoute route = new ActiveRoute(world, companion.getOwnerUuid(), target, options, stillValid, future, first);
        ACTIVE.put(companion.getUuid(), route);
        companion.getNavigation().stop();
        return future;
    }

    /** 每 server tick 由 CompanionEntity.tick() 调用，推进物理移动。 */
    public static void tick(CompanionEntity companion) {
        if (companion == null || companion.getWorld().isClient) return;
        ActiveRoute r = ACTIVE.get(companion.getUuid());
        if (r == null) return;

        if (r.future.isDone()) {
            ACTIVE.remove(companion.getUuid(), r);
            return;
        }
        if (companion.isRemoved() || companion.getWorld() != r.world) {
            ACTIVE.remove(companion.getUuid(), r);
            r.future.complete("寻路中断：伴侣状态变化。");
            return;
        }
        if (r.stillValid != null && !r.stillValid.getAsBoolean()) {
            cancel(companion, "（已急停，walk 停止）");
            return;
        }
        // 总限时 45 秒保护（覆盖百格分段跑图）
        if (System.currentTimeMillis() - r.startMs > 45_000) {
            BlockPos p = companion.getBlockPos();
            ACTIVE.remove(companion.getUuid(), r);
            r.future.complete("walk 超时，当前位于 " + p.getX() + "," + p.getY() + "," + p.getZ()
                    + (r.bridgesPlaced > 0 ? "（途中免费搭桥 " + r.bridgesPlaced + " 格）" : "") + "。");
            return;
        }

        // 关闭身后刚走过的木门
        if (r.doorToClose != null) {
            double dSq = companion.squaredDistanceTo(r.doorToClose.getX() + 0.5, r.doorToClose.getY(), r.doorToClose.getZ() + 0.5);
            if (dSq > 5.0) {
                setDoorOpen(r.world, r.doorToClose, false);
                r.doorToClose = null;
            }
        }

        // 检查是否已抵达最终目标（精确模式 radSq<=1 时要求落点距目标 <1.1 格且高度差 <=0.65，防止站门外或梯子半腰提前报到）
        double arriveSq = r.options.arrivalRadiusSq <= 1 ? 1.15 : Math.max(2.0, r.options.arrivalRadiusSq);
        double maxDy = r.options.arrivalRadiusSq <= 1 ? 0.65 : 1.5;
        if (isCloseTo(companion, r.goal.getX() + 0.5, r.goal.getY(), r.goal.getZ() + 0.5, arriveSq, maxDy)) {
            ACTIVE.remove(companion.getUuid(), r);
            companion.getNavigation().stop();
            String bridgeNote = r.bridgesPlaced > 0 ? "（途中已免费搭桥/垫脚 " + r.bridgesPlaced + " 格）" : "";
            r.future.complete("已到 " + r.goal.getX() + "," + r.goal.getY() + "," + r.goal.getZ() + bridgeNote + "。");
            return;
        }

        // 当前段全部路标走完
        if (r.idx >= r.steps.size()) {
            if (r.currentPartial && r.segmentsUsed < MAX_SEGMENTS) {
                replanNextSegment(companion, r, true);
                return;
            }
            BlockPos p = companion.getBlockPos();
            ACTIVE.remove(companion.getUuid(), r);
            companion.getNavigation().stop();
            String bridgeNote = r.bridgesPlaced > 0 ? "（途中已免费搭桥/垫脚 " + r.bridgesPlaced + " 格）" : "";
            double finalAcceptSq = Math.max(3.25, r.options.arrivalRadiusSq + 2.25);
            String prefix = isCloseTo(companion, r.goal.getX() + 0.5, r.goal.getY(), r.goal.getZ() + 0.5, finalAcceptSq, 1.5)
                    ? "已到 " + r.goal.getX() + "," + r.goal.getY() + "," + r.goal.getZ()
                    : "已接近目标，当前位于 " + p.getX() + "," + p.getY() + "," + p.getZ();
            r.future.complete(prefix + bridgeNote + "。");
            return;
        }

        VoxelAStar.NavStep step = r.steps.get(r.idx);
        double tx = step.x + 0.5;
        double ty = step.y;
        double tz = step.z + 0.5;

        // 执行该步的开门/搭桥/清叶前置编辑（只做一次）
        if (!r.editAppliedForStep) {
            r.editAppliedForStep = true;
            applyStepEdit(companion, r, step);
        }

        // 停用原版 Navigation 防止冲突，用 MoveControl / Velocity 精确驱动
        companion.getNavigation().stop();
        companion.getLookControl().lookAt(tx, ty + companion.getStandingEyeHeight(), tz, 35.0F, 35.0F);

        if (step.kind == VoxelAStar.KIND_CLIMB) {
            driveClimb(companion, tx, ty, tz);
        } else if (step.kind == VoxelAStar.KIND_JUMP_GAP) {
            driveParkour(companion, tx, ty, tz);
        } else if (step.kind == VoxelAStar.KIND_PILLAR) {
            companion.getMoveControl().moveTo(tx, ty, tz, 1.0);
            companion.getJumpControl().setActive();
        } else {
            double speed = step.kind == VoxelAStar.KIND_SWIM ? 1.15 : 1.05;
            companion.getMoveControl().moveTo(tx, ty, tz, speed);
            if (step.kind == VoxelAStar.KIND_ASCEND || (ty - companion.getY() > 0.45 && companion.isOnGround())) {
                companion.getJumpControl().setActive();
            }
        }

        // 推进判定：爬梯或垂直垫高时要求真实高度接近台阶顶面（0.30 格内），防止半腰提前离梯
        double dx = companion.getX() - tx;
        double dz = companion.getZ() - tz;
        double dy = Math.abs(companion.getY() - ty);
        double dSq = dx * dx + dz * dz;
        double horizTol = step.kind == VoxelAStar.KIND_CLIMB ? 0.45 : 0.65;
        double vertTol = (step.kind == VoxelAStar.KIND_CLIMB || step.kind == VoxelAStar.KIND_PILLAR) ? 0.30 : 0.85;
        if (dSq <= horizTol * horizTol && dy <= vertTol) {
            r.idx++;
            r.stallTicks = 0;
            r.lastDistToStepSq = Double.MAX_VALUE;
            r.editAppliedForStep = false;
            return;
        }

        // 卡顿检测与局部自愈重规划
        if (dSq < r.lastDistToStepSq - 0.04) {
            r.lastDistToStepSq = dSq;
            r.stallTicks = 0;
        } else {
            r.stallTicks++;
            if (r.stallTicks == 20 && companion.isOnGround()) {
                companion.getJumpControl().setActive();
            }
            if (r.stallTicks >= STEP_STALL_TICKS) {
                if (r.replansLeft > 0) {
                    r.replansLeft--;
                    replanNextSegment(companion, r, false);
                } else {
                    BlockPos cur = companion.getBlockPos();
                    ACTIVE.remove(companion.getUuid(), r);
                    r.future.complete("卡在 " + cur.getX() + "," + cur.getY() + "," + cur.getZ() + "：路线受阻，无法继续前进。");
                }
            }
        }
    }

    private static void replanNextSegment(CompanionEntity companion, ActiveRoute r, boolean isSegmentAdvance) {
        BlockPos cur = companion.getBlockPos();
        VoxelAStar.SearchResult next = VoxelAStar.plan(
                new ServerNavWorld(r.world),
                cur.getX(), cur.getY(), cur.getZ(),
                r.goal.getX(), r.goal.getY(), r.goal.getZ(),
                r.options);
        if (!next.found || next.steps.isEmpty()) {
            ACTIVE.remove(companion.getUuid(), r);
            r.future.complete("卡在 " + cur.getX() + "," + cur.getY() + "," + cur.getZ()
                    + "：后续找不到通路（" + next.failureReason + "）。");
            return;
        }
        r.steps = next.steps;
        r.idx = 0;
        r.currentPartial = next.partial;
        if (isSegmentAdvance) r.segmentsUsed++;
        r.stallTicks = 0;
        r.lastDistToStepSq = Double.MAX_VALUE;
        r.editAppliedForStep = false;
    }

    private static void applyStepEdit(CompanionEntity companion, ActiveRoute r, VoxelAStar.NavStep step) {
        if (!step.hasEdit) return;
        BlockPos editPos = new BlockPos(step.editX, step.editY, step.editZ);
        if (step.kind == VoxelAStar.KIND_DOOR) {
            if (setDoorOpen(r.world, editPos, true)) {
                companion.swingHand(Hand.MAIN_HAND);
                r.doorToClose = editPos;
            }
            return;
        }
        if ((step.kind == VoxelAStar.KIND_BRIDGE || step.kind == VoxelAStar.KIND_PILLAR) && r.options.allowBridge) {
            BlockState existing = r.world.getBlockState(editPos);
            if (existing.isAir() || existing.isIn(BlockTags.REPLACEABLE) || !existing.getFluidState().isEmpty()) {
                r.world.setBlockState(editPos, Blocks.OAK_PLANKS.getDefaultState(), 3);
                companion.swingHand(Hand.MAIN_HAND);
                r.bridgesPlaced++;
            }
            return;
        }
        if (step.kind == VoxelAStar.KIND_BREAK_SOFT && r.options.allowBreakSoft) {
            BlockState existing = r.world.getBlockState(editPos);
            if (existing.isIn(BlockTags.LEAVES)) {
                r.world.breakBlock(editPos, false);
                companion.swingHand(Hand.MAIN_HAND);
            }
        }
    }

    private static void driveClimb(CompanionEntity companion, double tx, double ty, double tz) {
        Vec3d vel = companion.getVelocity();
        double vx = (tx - companion.getX()) * 0.25;
        double vz = (tz - companion.getZ()) * 0.25;
        double vy = ty >= companion.getY() - 0.1 ? 0.22 : -0.16;
        companion.setVelocity(Math.max(-0.2, Math.min(0.2, vx)), vy, Math.max(-0.2, Math.min(0.2, vz)));
        companion.fallDistance = 0.0F;
    }

    private static void driveParkour(CompanionEntity companion, double tx, double ty, double tz) {
        companion.getMoveControl().moveTo(tx, ty, tz, 1.3);
        double dx = tx - companion.getX();
        double dz = tz - companion.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (companion.isOnGround() && horiz > 1.2) {
            companion.getJumpControl().setActive();
        }
    }

    private static boolean setDoorOpen(ServerWorld world, BlockPos pos, boolean open) {
        BlockState st = world.getBlockState(pos);
        if (st.getBlock() instanceof DoorBlock && st.isIn(BlockTags.WOODEN_DOORS)) {
            if (!Boolean.valueOf(open).equals(st.get(DoorBlock.OPEN))) {
                world.setBlockState(pos, st.with(DoorBlock.OPEN, open), 3);
                BlockState up = world.getBlockState(pos.up());
                if (up.getBlock() instanceof DoorBlock) {
                    world.setBlockState(pos.up(), up.with(DoorBlock.OPEN, open), 3);
                }
                return true;
            }
            return false;
        }
        if (st.getBlock() instanceof FenceGateBlock) {
            if (!Boolean.valueOf(open).equals(st.get(FenceGateBlock.OPEN))) {
                world.setBlockState(pos, st.with(FenceGateBlock.OPEN, open), 3);
                return true;
            }
        }
        return false;
    }

    private static boolean isCloseTo(CompanionEntity c, double tx, double ty, double tz, double radSq, double maxDy) {
        double dx = c.getX() - tx;
        double dz = c.getZ() - tz;
        return dx * dx + dz * dz <= radSq && Math.abs(c.getY() - ty) <= maxDy;
    }
}
