/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package cn.shabaoai.companion.ai;

import net.minecraft.block.BlockState;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 建筑内部 3D 可达性校验器（BFS + 断点局部地形图 + 完工跨楼层自检）。
 */
final class BuildPathVerifier {

    private BuildPathVerifier() {}

    static String executeVerifyPath(ServerPlayerEntity player, AgentAction action) {
        ServerWorld world = player.getServerWorld();
        int fromX = action.x, fromY = action.y, fromZ = action.z;
        if (action.floor != null) {
            int fy = BuildMemory.getFloorY(player.getUuid(), action.floor);
            if (fy == Integer.MIN_VALUE) {
                return "[可达性检查] 楼层 " + action.floor + " 未在建筑记忆中记录，无法校验。"
                        + "请先建楼板再 verify_path。";
            }
            fromY = fy + 1;
            if (fromX == 0 && fromZ == 0) {
                int[] center = BuildMemory.getLatestBuildCenter(player.getUuid());
                if (center == null) {
                    return "[可达性检查] 楼层模式缺少 XZ 坐标，且建筑记忆中无建筑中心可锚定。"
                            + "请用坐标模式显式传 from_x/from_z 与 to_x/to_z（楼梯井坐标）";
                }
                fromX = center[0];
                fromZ = center[2];
            }
        }
        int toX, toY, toZ;
        if (action.offsets == null || action.offsets.isEmpty()) {
            return "[可达性检查] 缺少终点坐标";
        }
        toX = action.offsets.get(0)[0];
        toY = action.offsets.get(0)[1];
        toZ = action.offsets.get(0)[2];
        if (action.queryBlockId != null) {
            try {
                int toFloor = Integer.parseInt(action.queryBlockId);
                int fy = BuildMemory.getFloorY(player.getUuid(), toFloor);
                if (fy != Integer.MIN_VALUE) toY = fy + 1;
            } catch (Exception ignored) {}
            if (toX == 0 && toZ == 0) {
                int[] center = BuildMemory.getLatestBuildCenter(player.getUuid());
                if (center == null) {
                    return "[可达性检查] 终点缺少 XZ 坐标，且建筑记忆中无建筑中心可锚定。"
                            + "请用坐标模式显式传 to_x/to_z（楼梯井坐标）";
                }
                toX = center[0];
                toZ = center[2];
            }
        }
        if (!isAir(world, toX, toY, toZ)
                && isAir(world, toX, toY + 1, toZ)
                && isAir(world, toX, toY + 2, toZ)) {
            toY += 1;
        }
        if (!isAir(world, fromX, fromY, fromZ)
                && isAir(world, fromX, fromY + 1, fromZ)
                && isAir(world, fromX, fromY + 2, fromZ)) {
            fromY += 1;
        }
        AgentLogger.logInfo("AI verify_path: (" + fromX + "," + fromY + "," + fromZ
                + ") -> (" + toX + "," + toY + "," + toZ + ")");
        Set<Long> visited = new HashSet<>();
        Deque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{fromX, fromY, fromZ, fromX, fromY, fromZ, -1});
        visited.add(BlockPos.asLong(fromX, fromY, fromZ));
        int maxNodes = 2000;
        int[] found = null;
        while (!queue.isEmpty() && visited.size() < maxNodes) {
            int[] node = queue.poll();
            int nx = node[0], ny = node[1], nz = node[2];
            if (nx == toX && ny == toY && nz == toZ) {
                found = node;
                break;
            }
            for (int[] nb : pathNeighbors(world, nx, ny, nz)) {
                long key = BlockPos.asLong(nb[0], nb[1], nb[2]);
                if (visited.add(key)) {
                    queue.add(new int[]{nb[0], nb[1], nb[2], nx, ny, nz, nb[3]});
                }
            }
        }
        if (found != null) {
            return "[可达性检查] (" + fromX + "," + fromY + "," + fromZ + ") -> ("
                    + toX + "," + toY + "," + toZ + ") ✅ 可达。"
                    + "沙包能从起点走到终点。";
        }
        int[] best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Long k : visited) {
            BlockPos bp = BlockPos.fromLong(k);
            int[] p = new int[]{bp.getX(), bp.getY(), bp.getZ()};
            int d = Math.abs(p[0] - toX) + Math.abs(p[1] - toY) + Math.abs(p[2] - toZ);
            if (d < bestDist) { bestDist = d; best = p; }
        }
        if (best == null) {
            return "[可达性检查] (" + fromX + "," + fromY + "," + fromZ + ") -> ("
                    + toX + "," + toY + "," + toZ + ") ❌ 起点本身不可站立或被阻挡。";
        }
        String reason = analyzeBreakpoint(world, best[0], best[1], best[2], toX, toY, toZ);
        return "[可达性检查] (" + fromX + "," + fromY + "," + fromZ + ") -> ("
                + toX + "," + toY + "," + toZ + ") ❌ 不可达。"
                + "断点 (" + best[0] + "," + best[1] + "," + best[2] + ")：" + reason;
    }

    static String runFinishPathCheck(ServerPlayerEntity player) {
        int floorCount = BuildMemory.getFloorCount(player.getUuid());
        if (floorCount < 2) return null;
        ServerWorld world = player.getServerWorld();
        int[] origin = BuildMemory.getLatestBuildCenter(player.getUuid());
        StringBuilder report = new StringBuilder();
        for (int f = 1; f < floorCount; f++) {
            int fy1 = BuildMemory.getFloorY(player.getUuid(), f);
            int fy2 = BuildMemory.getFloorY(player.getUuid(), f + 1);
            if (fy1 == Integer.MIN_VALUE || fy2 == Integer.MIN_VALUE) continue;
            int baseX = origin != null ? origin[0] : player.getBlockX();
            int baseZ = origin != null ? origin[2] : player.getBlockZ();
            boolean isRoof = world.getBlockState(new BlockPos(baseX, fy2 + 1, baseZ)).isAir()
                    && world.getBlockState(new BlockPos(baseX, fy2 + 2, baseZ)).isAir()
                    && world.getBlockState(new BlockPos(baseX, fy2 + 3, baseZ)).isAir();
            if (isRoof) continue;
            AgentAction vp = AgentAction.verifyPathForCheck(
                    baseX, fy1 + 1, baseZ, baseX, fy2 + 1, baseZ, f, f + 1);
            String result = executeVerifyPath(player, vp);
            if (result != null && result.contains("❌")) {
                report.append("\n").append(result);
            }
        }
        if (report.length() > 0) {
            return "[完工自检] 以下楼层对不可达（仅供日志，建议修复）：" + report;
        }
        return null;
    }

    private static List<int[]> pathNeighbors(ServerWorld world, int x, int y, int z) {
        List<int[]> out = new ArrayList<>();
        int[][] dirs = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int[] d : dirs) {
            int nx = x + d[0], nz = z + d[1];
            if (isWalkableTo(world, nx, y, nz)) out.add(new int[]{nx, y, nz, 0});
            if (isStairUp(world, nx, y + 1, nz)) out.add(new int[]{nx, y + 1, nz, 1});
            if (isWalkableTo(world, nx, y + 1, nz)
                    && isAir(world, x, y + 2, z) && isAir(world, nx, y + 2, nz)) {
                out.add(new int[]{nx, y + 1, nz, 2});
            }
            if (isWalkableTo(world, nx, y - 1, nz)) out.add(new int[]{nx, y - 1, nz, 0});
        }
        BlockState here = world.getBlockState(new BlockPos(x, y, z));
        if (isLadder(here) && isAir(world, x, y + 1, z) && isAir(world, x, y + 2, z)) {
            out.add(new int[]{x, y + 1, z, 3});
        }
        BlockState belowLadder = world.getBlockState(new BlockPos(x, y - 1, z));
        if (isLadder(belowLadder) && isAir(world, x, y, z)) {
            out.add(new int[]{x, y - 1, z, 3});
        }
        return out;
    }

    private static boolean isWalkableTo(ServerWorld world, int x, int y, int z) {
        BlockState below = world.getBlockState(new BlockPos(x, y - 1, z));
        BlockState self = world.getBlockState(new BlockPos(x, y, z));
        BlockState above = world.getBlockState(new BlockPos(x, y + 1, z));
        boolean selfPassable = self.isAir() || isDoor(self)
                || self.getBlock() instanceof StairsBlock;
        boolean abovePassable = above.isAir() || isDoor(above);
        return (below.isSolidBlock(world, new BlockPos(x, y - 1, z)) || isLadder(below)
                || below.getBlock() instanceof StairsBlock)
                && selfPassable && abovePassable;
    }

    private static boolean isDoor(BlockState s) {
        return s.getBlock() instanceof DoorBlock;
    }

    private static boolean isStairUp(ServerWorld world, int x, int y, int z) {
        BlockState s = world.getBlockState(new BlockPos(x, y, z));
        return s.getBlock() instanceof StairsBlock
                && world.getBlockState(new BlockPos(x, y + 1, z)).isAir()
                && world.getBlockState(new BlockPos(x, y + 2, z)).isAir();
    }

    private static boolean isAir(ServerWorld world, int x, int y, int z) {
        return world.getBlockState(new BlockPos(x, y, z)).isAir();
    }

    private static boolean isLadder(BlockState s) {
        return s.getBlock() instanceof LadderBlock;
    }

    private static String analyzeBreakpoint(ServerWorld world, int bx, int by, int bz,
                                            int tx, int ty, int tz) {
        String localMap = renderLocalMap(world, bx, by, bz, tx, ty, tz);
        if (!isWalkableTo(world, tx, ty, tz)) {
            BlockState below = world.getBlockState(new BlockPos(tx, ty - 1, tz));
            if (!below.isSolidBlock(world, new BlockPos(tx, ty - 1, tz))) {
                return "终点 (" + tx + "," + ty + "," + tz + ") 下方无实心方块，无法站立。"
                        + "修复：在 (" + tx + "," + (ty - 1) + "," + tz + ") 补一格实心方块。"
                        + localMap;
            }
            return "终点 (" + tx + "," + ty + "," + tz + ") 上方 2 格不是空气，被挡住。" + localMap;
        }
        if (Math.abs(ty - by) >= 2) {
            return "需上升 " + (ty - by) + " 格但无楼梯/梯子连接。"
                    + "修复：在断点 (" + bx + "," + by + "," + bz + ") 与终点 ("
                    + tx + "," + ty + "," + tz + ") 之间建 shape:stairwell，"
                    + "末级 Y 对齐 " + (ty - 1) + "（target_y=" + (ty - 1) + "）。"
                    + "沙包不会爬梯子(ladder)，必须用 stairwell（style=spiral/switchback）。" + localMap;
        }
        return "水平方向被阻挡，可能墙挡路。修复：在 (" + bx + "~" + tx + ",y=" + by + "," + bz + "~" + tz
                + ") 路径上挖 2 格高通道。" + localMap;
    }

    private static String renderLocalMap(ServerWorld world, int bx, int by, int bz,
                                         int tx, int ty, int tz) {
        StringBuilder sb = new StringBuilder("\n[断点局部图 x±3 z±3 y±2]\n");
        for (int y = by + 2; y >= by - 2; y--) {
            sb.append("y=").append(y).append(" ");
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    int x = bx + dx, z = bz + dz;
                    if (x == bx && z == bz && y == by) { sb.append("★"); continue; }
                    if (x == tx && z == tz && y == ty) { sb.append("☆"); continue; }
                    BlockState s = world.getBlockState(new BlockPos(x, y, z));
                    if (s.isAir()) sb.append("·");
                    else if (s.getBlock() instanceof StairsBlock) sb.append("▛");
                    else sb.append("█");
                }
            }
            sb.append("\n");
        }
        sb.append("★=断点 ☆=终点 █=方块 ▛=楼梯 ·=空气");
        return sb.toString();
    }
}
