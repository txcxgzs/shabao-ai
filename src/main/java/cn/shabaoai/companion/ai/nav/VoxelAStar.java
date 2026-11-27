/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * 轻量 3D 加权 A* 寻路器（VoxelAStar）。
 *
 * <p>特性：
 * <ul>
 *   <li>支持平走、斜走、上跳 1 格、安全下跳 1~3 格、自动开门、爬梯子、1~2 格跑酷跨沟、游泳；</li>
 *   <li>开启 {@code allowBridge} 时，仅在常规路径绕不通或代价过高时规划免费搭桥/垫脚（高代价抑制乱搭）；</li>
 *   <li>对岩浆/火等危险格周边施加 1 格安全缓冲罚分；</li>
 *   <li>超出节点预算时返回分段最接近目标的局部路径（{@code partial=true}），支持百格以上接力寻路。</li>
 * </ul>
 */
public final class VoxelAStar {

    public static final int KIND_WALK = 1;
    public static final int KIND_ASCEND = 2;
    public static final int KIND_DROP = 3;
    public static final int KIND_DOOR = 4;
    public static final int KIND_CLIMB = 5;
    public static final int KIND_JUMP_GAP = 6;
    public static final int KIND_SWIM = 7;
    public static final int KIND_BRIDGE = 8;
    public static final int KIND_PILLAR = 9;
    public static final int KIND_BREAK_SOFT = 10;

    private static final double HEURISTIC_WEIGHT = 1.35;
    private static final int[][] CARDINAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONAL = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    public static final class NavStep {
        public final int kind;
        public final int x;
        public final int y;
        public final int z;
        public final int editX;
        public final int editY;
        public final int editZ;
        public final boolean hasEdit;

        public NavStep(int kind, int x, int y, int z, int editX, int editY, int editZ, boolean hasEdit) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.z = z;
            this.editX = editX;
            this.editY = editY;
            this.editZ = editZ;
            this.hasEdit = hasEdit;
        }
    }

    public static final class SearchResult {
        public final boolean found;
        public final boolean partial;
        public final List<NavStep> steps;
        public final int expandedNodes;
        public final String failureReason;

        public SearchResult(boolean found, boolean partial, List<NavStep> steps, int expandedNodes, String failureReason) {
            this.found = found;
            this.partial = partial;
            this.steps = steps;
            this.expandedNodes = expandedNodes;
            this.failureReason = failureReason;
        }
    }

    private static final class Node implements Comparable<Node> {
        final long key;
        final int x, y, z;
        final double feetY;
        final int kindFromParent;
        final int editX, editY, editZ;
        final boolean hasEdit;
        final Node parent;
        double g;
        double f;
        final double h;

        Node(long key, int x, int y, int z, double feetY, int kindFromParent,
             int editX, int editY, int editZ, boolean hasEdit, Node parent, double g, double h) {
            this.key = key;
            this.x = x;
            this.y = y;
            this.z = z;
            this.feetY = feetY;
            this.kindFromParent = kindFromParent;
            this.editX = editX;
            this.editY = editY;
            this.editZ = editZ;
            this.hasEdit = hasEdit;
            this.parent = parent;
            this.g = g;
            this.h = h;
            this.f = g + HEURISTIC_WEIGHT * h;
        }

        @Override
        public int compareTo(Node o) {
            return Double.compare(this.f, o.f);
        }
    }

    private VoxelAStar() {}

    public static SearchResult plan(NavWorld world,
                                    int sx, int sy, int sz,
                                    int gx, int gy, int gz,
                                    NavOptions opt) {
        if (world == null || opt == null) {
            return new SearchResult(false, false, List.of(), 0, "null_world_or_options");
        }
        double startFeet = initialFeet(world, sx, sy, sz);
        long startKey = pack(sx, sy, sz);
        double startH = heuristic(sx, sy, sz, gx, gy, gz);

        PriorityQueue<Node> open = new PriorityQueue<>();
        Map<Long, Node> best = new HashMap<>();
        Node startNode = new Node(startKey, sx, sy, sz, startFeet, 0, 0, 0, 0, false, null, 0.0, startH);
        open.add(startNode);
        best.put(startKey, startNode);

        Node bestProgress = startNode;
        int expanded = 0;

        while (!open.isEmpty() && expanded < opt.maxNodes) {
            Node cur = open.poll();
            Node canonical = best.get(cur.key);
            if (canonical != cur && canonical != null && cur.g > canonical.g) continue;
            expanded++;

            if (isAtGoal(cur.x, cur.y, cur.z, gx, gy, gz, opt.arrivalRadiusSq)) {
                return new SearchResult(true, false, reconstruct(cur), expanded, "");
            }
            if (cur.h < bestProgress.h - 0.5) {
                bestProgress = cur;
            }

            expandNeighbors(world, cur, gx, gy, gz, opt, open, best);
        }

        // 仅在搜索预算耗尽（目标较远尚未搜完）且已向终点推进 >= 3 格时返回局部前瞻段；
        // 若 open 已空说明局部可达连通域已全部搜完仍无通路，绝不返回假 partial 段
        double startDistSq = distSq(sx, sy, sz, gx, gy, gz);
        double bestDistSq = distSq(bestProgress.x, bestProgress.y, bestProgress.z, gx, gy, gz);
        if (expanded >= opt.maxNodes
                && bestProgress != startNode && bestProgress.parent != null
                && (startDistSq - bestDistSq >= 9.0 || distSq(sx, sy, sz, bestProgress.x, bestProgress.y, bestProgress.z) >= 9.0)) {
            return new SearchResult(true, true, reconstruct(bestProgress), expanded, "segment_frontier");
        }
        String reason = expanded >= opt.maxNodes ? "search_budget_exhausted" : "no_reachable_path";
        return new SearchResult(false, false, List.of(), expanded, reason);
    }

    private static void expandNeighbors(NavWorld world, Node cur, int gx, int gy, int gz,
                                        NavOptions opt, PriorityQueue<Node> open, Map<Long, Node> best) {
        int x = cur.x, y = cur.y, z = cur.z;
        double f0 = cur.feetY;

        // 1. 东南西北四向扩展：平走 / 上台阶 / 下落 / 门 / 游泳 / 跑酷跨沟 / 免费搭桥
        for (int[] dir : CARDINAL) {
            int dx = dir[0], dz = dir[1];
            int nx = x + dx, nz = z + dz;
            if (!world.isLoaded(nx, y, nz)) continue;

            // a) 先查同一高度或 +1 / -1..-3 落地
            if (!tryStepCardinal(world, cur, nx, y, nz, gx, gy, gz, opt, open, best)) {
                boolean onSolidOrBridge = isStandingSolid(world, cur, x, y, z);
                boolean nextHasFloor = !Double.isNaN(floorOrVirtual(world, cur, nx, y, nz));
                // b) 同高前后无落脚且起点在实地上 → 尝试跳 1~2 格沟（优先于搭桥）
                if (opt.allowParkour && onSolidOrBridge && !nextHasFloor) {
                    tryParkour(world, cur, dx, dz, gx, gy, gz, opt, open, best);
                }
                // c) 仍然悬空且允许搭桥 → 在 (nx, y-1, nz) 搭 1 块免费临时桥（高代价，避免乱搭）
                if (opt.allowBridge && onSolidOrBridge && !nextHasFloor) {
                    tryBridge(world, cur, nx, y, nz, gx, gy, gz, opt, open, best);
                }
            }
        }

        // 2. 对角移动（仅在双侧正交通道也安全可过时允许，防卡墙角和擦边踩岩浆）
        for (int[] dir : DIAGONAL) {
            int dx = dir[0], dz = dir[1];
            int nx = x + dx, nz = z + dz;
            if (!world.isLoaded(nx, y, nz)) continue;
            if (!canPassDiagonalCorner(world, x + dx, y, z, f0, opt)
                    || !canPassDiagonalCorner(world, x, y, z + dz, f0, opt)) {
                continue;
            }
            double f1 = world.floorHeight(nx, y, nz);
            if (!Double.isNaN(f1) && f1 - f0 <= world.stepHeight() + 0.05 && f0 - f1 <= 0.65) {
                int cell = world.cellType(nx, y, nz);
                if (cell != NavWorld.CELL_HAZARD
                        && world.hasClearance(nx, f1, nz, opt.allowDoors, false)) {
                    double penalty = hazardBufferPenalty(world, nx, y, nz);
                    relax(open, best, cur, nx, y, nz, f1, KIND_WALK, 0, 0, 0, false,
                            1.414 + penalty, gx, gy, gz);
                }
            }
        }

        // 3. 垂直爬梯子 / 藤蔓（CLIMBABLE）
        if (opt.allowClimb) {
            int curCell = world.cellType(x, y, z);
            int belowCell = world.cellType(x, y - 1, z);
            int aboveCell = world.cellType(x, y + 1, z);
            if ((curCell == NavWorld.CELL_CLIMBABLE || aboveCell == NavWorld.CELL_CLIMBABLE)
                    && y + 1 < world.maxY()
                    && world.hasClearance(x, y + 1.0, z, opt.allowDoors, false)) {
                relax(open, best, cur, x, y + 1, z, y + 1.0, KIND_CLIMB, 0, 0, 0, false, 2.2, gx, gy, gz);
            }
            if ((curCell == NavWorld.CELL_CLIMBABLE || belowCell == NavWorld.CELL_CLIMBABLE)
                    && y - 1 > world.minY()
                    && world.hasClearance(x, y - 1.0, z, opt.allowDoors, false)) {
                relax(open, best, cur, x, y - 1, z, y - 1.0, KIND_CLIMB, 0, 0, 0, false, 2.0, gx, gy, gz);
            }
        }

        // 4. 原地起跳垫高一格（PILLAR：允许搭桥垫脚且头顶净空允许时）
        if (opt.allowBridge && isStandingSolid(world, cur, x, y, z)
                && world.cellType(x, y, z) == NavWorld.CELL_PASSABLE
                && y + 1 < world.maxY()
                && world.hasClearance(x, y + 1.0, z, opt.allowDoors, opt.allowBreakSoft)) {
            int headCell = world.cellType(x, y + 2, z);
            if (headCell != NavWorld.CELL_SOLID && headCell != NavWorld.CELL_HAZARD) {
                relax(open, best, cur, x, y + 1, z, y + 1.0, KIND_PILLAR, x, y, z, true, 22.0, gx, gy, gz);
            }
        }
    }

    private static boolean tryStepCardinal(NavWorld world, Node cur,
                                           int nx, int y, int nz,
                                           int gx, int gy, int gz,
                                           NavOptions opt, PriorityQueue<Node> open, Map<Long, Node> best) {
        double f0 = cur.feetY;

        // 同层、高一层、低 1~3 层扫描落脚点
        for (int dy = 1; dy >= -3; dy--) {
            int ny = y + dy;
            if (ny < world.minY() || ny >= world.maxY()) continue;
            if (!world.isLoaded(nx, ny, nz)) continue;

            int cellAt = world.cellType(nx, ny, nz);
            if (cellAt == NavWorld.CELL_HAZARD) continue;

            // 特殊通行：水里游泳 / 爬上梯子柱
            if (dy == 0 && opt.allowSwim && cellAt == NavWorld.CELL_WATER
                    && world.hasClearance(nx, ny, nz, opt.allowDoors, false)) {
                double pen = hazardBufferPenalty(world, nx, ny, nz);
                relax(open, best, cur, nx, ny, nz, ny, KIND_SWIM, 0, 0, 0, false, 3.0 + pen, gx, gy, gz);
                return true;
            }
            if (dy == 0 && opt.allowClimb && cellAt == NavWorld.CELL_CLIMBABLE
                    && world.hasClearance(nx, ny, nz, opt.allowDoors, false)) {
                relax(open, best, cur, nx, ny, nz, ny, KIND_CLIMB, 0, 0, 0, false, 2.2, gx, gy, gz);
                return true;
            }

            double f1 = floorOrVirtual(world, cur, nx, ny, nz);
            if (Double.isNaN(f1)) continue;

            double heightDiff = f1 - f0;
            if (heightDiff > 1.08) continue; // 单步最多跳上一格高

            // 检查起跳点上空（上升时从 cur.y+2 净空需要够）
            if (heightDiff > world.stepHeight() + 0.05) {
                if (!world.hasClearance(cur.x, cur.y + 1.0, cur.z, opt.allowDoors, opt.allowBreakSoft)) {
                    continue;
                }
            }
            // 下落时检查入口列 (nx, y) 身体能否通过再往下掉
            if (dy < 0 && !world.hasClearance(nx, y, nz, opt.allowDoors, false)) {
                continue;
            }

            boolean usedDoor = (cellAt == NavWorld.CELL_DOOR_CLOSED || world.cellType(nx, ny + 1, nz) == NavWorld.CELL_DOOR_CLOSED);
            boolean clearNormal = world.hasClearance(nx, f1, nz, opt.allowDoors, false);
            boolean usedBreakSoft = !clearNormal && opt.allowBreakSoft
                    && world.hasClearance(nx, f1, nz, opt.allowDoors, true);
            if (!clearNormal && !usedBreakSoft) continue;

            // 不在水中/岩浆上落脚
            int supportCell = world.cellType(nx, ny - 1, nz);
            if (supportCell == NavWorld.CELL_HAZARD) continue;

            int kind;
            double cost;
            int ex = 0, ey = 0, ez = 0;
            boolean hasEdit = false;
            if (usedBreakSoft) {
                kind = KIND_BREAK_SOFT;
                cost = 10.0;
                int softY = world.cellType(nx, ny + 1, nz) == NavWorld.CELL_SOFT_BLOCKING ? ny + 1 : ny;
                ex = nx; ey = softY; ez = nz; hasEdit = true;
            } else if (usedDoor) {
                kind = KIND_DOOR;
                cost = 2.2;
                ex = nx; ey = ny; ez = nz; hasEdit = true;
            } else if (heightDiff > world.stepHeight() + 0.05) {
                kind = KIND_ASCEND;
                cost = 1.8;
            } else if (dy < 0) {
                kind = KIND_DROP;
                cost = 1.4 + (-dy) * 0.6;
            } else {
                kind = KIND_WALK;
                cost = 1.0;
            }

            cost += hazardBufferPenalty(world, nx, ny, nz);
            relax(open, best, cur, nx, ny, nz, f1, kind, ex, ey, ez, hasEdit, cost, gx, gy, gz);
            return true;
        }
        return false;
    }

    private static void tryParkour(NavWorld world, Node cur, int dx, int dz,
                                   int gx, int gy, int gz,
                                   NavOptions opt, PriorityQueue<Node> open, Map<Long, Node> best) {
        int x = cur.x, y = cur.y, z = cur.z;
        // 起跳头顶多留半格空间
        if (!world.hasClearance(x, y + 0.8, z, opt.allowDoors, false)) return;

        // span=2 越过 1 格沟；span=3 越过 2 格沟
        for (int span = 2; span <= 3; span++) {
            int midX = x + dx * (span - 1);
            int midZ = z + dz * (span - 1);
            if (!world.isLoaded(midX, y, midZ) || !world.hasClearance(midX, y + 0.8, midZ, false, false)) {
                return;
            }
            int tx = x + dx * span;
            int tz = z + dz * span;
            if (!world.isLoaded(tx, y, tz)) return;
            if (world.cellType(tx, y, tz) == NavWorld.CELL_HAZARD) continue;
            double landF = world.floorHeight(tx, y, tz);
            if (!Double.isNaN(landF)
                    && landF - cur.feetY <= world.stepHeight() + 0.05
                    && world.hasClearance(tx, landF, tz, opt.allowDoors, false)) {
                double pen = hazardBufferPenalty(world, tx, y, tz);
                relax(open, best, cur, tx, y, tz, landF, KIND_JUMP_GAP, 0, 0, 0, false,
                        3.5 * span + pen, gx, gy, gz);
                return;
            }
        }
    }

    private static void tryBridge(NavWorld world, Node cur, int nx, int y, int nz,
                                  int gx, int gy, int gz,
                                  NavOptions opt, PriorityQueue<Node> open, Map<Long, Node> best) {
        if (y - 1 < world.minY()) return;
        int underCell = world.cellType(nx, y - 1, nz);
        // 仅允许在空气/水/柔软可替换格上放免费临时桥块（不可替换实心或破坏建筑）
        if (underCell == NavWorld.CELL_SOLID || underCell == NavWorld.CELL_DOOR_CLOSED) return;
        // 脚下如果本身是岩浆，先跳过避免把桥直接泡岩浆风险边；除非上方悬空安全层
        int atCell = world.cellType(nx, y, nz);
        if (atCell == NavWorld.CELL_HAZARD) return;
        if (!world.hasClearance(nx, y, nz, opt.allowDoors, opt.allowBreakSoft)) return;

        double pen = hazardBufferPenalty(world, nx, y, nz);
        // 高代价（18.0）抑制日常乱搭桥：绕 15 格以内路始终优先于搭桥
        relax(open, best, cur, nx, y, nz, (double) y, KIND_BRIDGE, nx, y - 1, nz, true,
                18.0 + pen, gx, gy, gz);
    }

    private static boolean canPassDiagonalCorner(NavWorld world, int cx, int y, int cz, double feetY, NavOptions opt) {
        if (!world.isLoaded(cx, y, cz)) return false;
        int cell = world.cellType(cx, y, cz);
        if (cell == NavWorld.CELL_HAZARD || cell == NavWorld.CELL_DOOR_CLOSED) return false;
        return world.hasClearance(cx, feetY, cz, false, false);
    }

    private static double hazardBufferPenalty(NavWorld world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.cellType(x + dx, y, z + dz) == NavWorld.CELL_HAZARD
                        || world.cellType(x + dx, y - 1, z + dz) == NavWorld.CELL_HAZARD) {
                    return 25.0;
                }
            }
        }
        return 0.0;
    }

    private static boolean hasVirtualBlockAt(Node cur, int x, int y, int z) {
        for (Node p = cur; p != null; p = p.parent) {
            if (p.hasEdit && (p.kindFromParent == KIND_BRIDGE || p.kindFromParent == KIND_PILLAR)
                    && p.editX == x && p.editY == y && p.editZ == z) {
                return true;
            }
        }
        return false;
    }

    private static double floorOrVirtual(NavWorld world, Node cur, int x, int y, int z) {
        double f = world.floorHeight(x, y, z);
        if (!Double.isNaN(f)) return f;
        if (hasVirtualBlockAt(cur, x, y - 1, z)) return y;
        return Double.NaN;
    }

    private static boolean isStandingSolid(NavWorld world, Node cur, int x, int y, int z) {
        int c = world.cellType(x, y, z);
        if (c == NavWorld.CELL_WATER || c == NavWorld.CELL_CLIMBABLE) return false;
        return !Double.isNaN(floorOrVirtual(world, cur, x, y, z));
    }

    private static double initialFeet(NavWorld world, int x, int y, int z) {
        double f = world.floorHeight(x, y, z);
        return Double.isNaN(f) ? y : f;
    }

    private static void relax(PriorityQueue<Node> open, Map<Long, Node> best,
                              Node parent, int nx, int ny, int nz, double feetY,
                              int kind, int ex, int ey, int ez, boolean hasEdit,
                              double stepCost, int gx, int gy, int gz) {
        long key = pack(nx, ny, nz);
        double ng = parent.g + stepCost;
        Node prev = best.get(key);
        if (prev != null && ng >= prev.g - 1e-6) return;
        double h = heuristic(nx, ny, nz, gx, gy, gz);
        Node next = new Node(key, nx, ny, nz, feetY, kind, ex, ey, ez, hasEdit, parent, ng, h);
        best.put(key, next);
        open.add(next);
    }

    private static List<NavStep> reconstruct(Node tail) {
        List<NavStep> out = new ArrayList<>();
        Node cur = tail;
        while (cur != null && cur.parent != null) {
            out.add(new NavStep(cur.kindFromParent, cur.x, cur.y, cur.z,
                    cur.editX, cur.editY, cur.editZ, cur.hasEdit));
            cur = cur.parent;
        }
        Collections.reverse(out);
        return out;
    }

    private static boolean isAtGoal(int x, int y, int z, int gx, int gy, int gz, int radSq) {
        int dx = x - gx;
        int dz = z - gz;
        int maxDy = radSq <= 1 ? 0 : 1;
        return dx * dx + dz * dz <= radSq && Math.abs(y - gy) <= maxDy;
    }

    private static double heuristic(int x, int y, int z, int gx, int gy, int gz) {
        double dx = Math.abs(x - gx);
        double dz = Math.abs(z - gz);
        double dy = Math.abs(y - gy);
        double flat = Math.min(dx, dz) * 1.414 + Math.abs(dx - dz);
        return flat + dy * 1.6;
    }

    private static double distSq(int x1, int y1, int z1, int x2, int y2, int z2) {
        double dx = x1 - x2, dy = y1 - y2, dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }

    /** 26-bit X, 12-bit Y (offset +2048), 26-bit Z 压缩键值 */
    private static long pack(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
                | (((long) (y + 2048) & 0xFFFL) << 26)
                | ((long) z & 0x3FFFFFFL);
    }
}
