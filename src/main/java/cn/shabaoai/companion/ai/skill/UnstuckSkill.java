/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.skill;

import cn.shabaoai.companion.ai.AgentLogger;
import cn.shabaoai.companion.ai.AgentRuntime;
import cn.shabaoai.companion.ai.EventBus;
import cn.shabaoai.companion.ai.GoalManager;
import cn.shabaoai.companion.ai.SkillManager;
import cn.shabaoai.companion.entity.CompanionEntity;
import cn.shabaoai.companion.entity.CompanionManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 物理脱困技能（0 次 LLM 调用，MOVEMENT 通道高优先级）。
 *
 * <p>当跟随或下矿帮手进行中、伴侣距离玩家超过 4 格且原地卡住超过 2.5 秒时短暂接管移动通道：
 * <ol>
 *   <li>先尝试黄金角（约 137°）侧前跨步 + 跳跃脱离地形卡点（最多连续 3 次，每次间隔 ≥ 1.5s）；</li>
 *   <li>若连续 3 次物理脱困仍未产生位移，再向大脑发布带坐标与卡点信息的 {@link EventBus.Type#STALLED}
 *       事件（30 秒冷静期），由 LLM 决定搭梯/挖路或提醒玩家。</li>
 * </ol>
 */
public final class UnstuckSkill implements SkillManager.Skill {

    private static final String ID = "unstuck";
    private static final long STUCK_THRESHOLD_MS = 2500;
    private static final long ATTEMPT_COOLDOWN_MS = 1500;
    private static final long STALLED_COOLDOWN_MS = 30_000;
    private static final double MIN_FOLLOW_GAP = 4.0;
    private static final double MAX_FOLLOW_GAP = 32.0;
    private static final int MAX_LOCAL_ATTEMPTS = 3;

    private static final class Tracker {
        BlockPos anchorPos;
        long anchorSinceMs;
        long lastAttemptMs;
        int attempts;
        long lastStalledMs;
        float yawDeg;
    }

    private final Map<UUID, Tracker> trackers = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public SkillManager.Channel channel() {
        return SkillManager.Channel.MOVEMENT;
    }

    @Override
    public int priority() {
        // 高于 FollowSkill(50)，低于护卫(90)与逃生(100)；仅在确认卡住时激活
        return 65;
    }

    @Override
    public boolean enabledByDefault() {
        return true;
    }

    @Override
    public void clearPlayerState() {
        trackers.clear();
    }

    @Override
    public void clearPlayerState(UUID player) {
        if (player != null) trackers.remove(player);
    }

    @Override
    public boolean shouldRun(ServerWorld world, GoalManager goals, UUID player) {
        GoalManager.Goal g = goals.get(player);
        if (g == null || g.status != GoalManager.Status.RUNNING) {
            trackers.remove(player);
            return false;
        }
        boolean followLike = "follow".equals(g.type) || "mine_assist".equals(g.type);
        if (!followLike || !CompanionManager.isFollowEnabled(player)) {
            trackers.remove(player);
            return false;
        }
        ServerPlayerEntity p = world.getServer().getPlayerManager().getPlayer(player);
        CompanionEntity c = CompanionManager.get(player);
        if (p == null || c == null || c.isRemoved()) {
            trackers.remove(player);
            return false;
        }
        double dist = c.distanceTo(p);
        if (dist <= MIN_FOLLOW_GAP || dist > MAX_FOLLOW_GAP) {
            trackers.remove(player);
            return false;
        }

        long now = System.currentTimeMillis();
        BlockPos cur = c.getBlockPos();
        Tracker t = trackers.computeIfAbsent(player, k -> {
            Tracker nt = new Tracker();
            nt.anchorPos = cur;
            nt.anchorSinceMs = now;
            nt.yawDeg = c.getYaw();
            return nt;
        });

        // 一旦离开原卡点 >= 1 格即重置计时与重试计数，交还 FollowSkill
        if (!cur.equals(t.anchorPos) && cur.getSquaredDistance(t.anchorPos) >= 1.5) {
            t.anchorPos = cur;
            t.anchorSinceMs = now;
            t.attempts = 0;
            return false;
        }

        return now - t.anchorSinceMs >= STUCK_THRESHOLD_MS
                && now - t.lastAttemptMs >= ATTEMPT_COOLDOWN_MS;
    }

    @Override
    public void run(ServerWorld world, GoalManager goals, UUID player) {
        try {
            doRun(world, player);
        } catch (Exception e) {
            AgentLogger.logError(0, "物理脱困技能异常: 玩家=" + player + " 原因=" + e);
        }
    }

    private void doRun(ServerWorld world, UUID player) {
        ServerPlayerEntity p = world.getServer().getPlayerManager().getPlayer(player);
        CompanionEntity c = CompanionManager.get(player);
        Tracker t = trackers.get(player);
        if (p == null || c == null || c.isRemoved() || t == null) return;

        long now = System.currentTimeMillis();
        t.lastAttemptMs = now;
        t.attempts++;

        // 黄金角约 137.5° 旋转尝试，避免在同一个墙角来回鬼畜撞墙
        t.yawDeg = (t.yawDeg + 137.5f) % 360.0f;
        double rad = Math.toRadians(t.yawDeg);
        double tx = c.getX() - Math.sin(rad) * 2.0;
        double tz = c.getZ() + Math.cos(rad) * 2.0;

        // 第 2 次脱困升级调用轻量 A*（允许开门、爬梯子、1~2 格跳沟，日常跟随禁止搭桥以免破坏地形）
        if (t.attempts == 2 && !cn.shabaoai.companion.ai.nav.VoxelPathDriver.isActive(c)) {
            cn.shabaoai.companion.ai.nav.VoxelPathDriver.walkTo(
                    world, c, p.getBlockPos(),
                    cn.shabaoai.companion.ai.nav.NavOptions.followDefaults(),
                    () -> CompanionManager.isFollowEnabled(player));
            AgentLogger.logInfo("物理脱困升级为 A* 绕障追踪主人: 玩家=" + player);
            return;
        }

        c.getNavigation().stop();
        c.getMoveControl().moveTo(tx, c.getY(), tz, 1.1);
        c.getJumpControl().setActive();
        AgentLogger.logInfo("物理脱困尝试 #" + t.attempts + " 玩家=" + player
                + " 位置=" + c.getBlockPos().toShortString() + " 目标朝向=" + Math.round(t.yawDeg));

        if (t.attempts >= MAX_LOCAL_ATTEMPTS) {
            t.attempts = 0;
            t.anchorSinceMs = now;
            if (now - t.lastStalledMs >= STALLED_COOLDOWN_MS) {
                t.lastStalledMs = now;
                double dist = c.distanceTo(p);
                String data = String.format("physical_stuck:pos=%d,%d,%d:dist=%.1f",
                        c.getBlockX(), c.getBlockY(), c.getBlockZ(), dist);
                AgentRuntime.get().events().publish(EventBus.Type.STALLED, player, data);
                AgentLogger.logInfo("物理脱困 3 次仍受阻，已上报 STALLED: " + data);
            }
        }
    }
}
