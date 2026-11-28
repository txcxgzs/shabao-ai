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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 建造形状展开与几何校验器：fill / wall / box / stairs / spiral / stairwell / floor / door / ladder / clear。
 */
final class ShapeExpander {

    private ShapeExpander() {}

    static final int MAX_SHAPE_BLOCKS = 50000;

    static String verifyStepGeometry(JsonObject stepObj) {
        List<int[]> offsets = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<int[]> airOffsets = new ArrayList<>();
        List<String> airIds = new ArrayList<>();
        try {
            expandShape(stepObj, offsets, ids, airOffsets, airIds);
        } catch (IllegalArgumentException ex) {
            return ex.getMessage();
        }
        return null;
    }

    static void expandShape(JsonObject stepObj, List<int[]> offsets, List<String> ids,
                            List<int[]> airOffsets, List<String> airIds) {
        String shape = str(stepObj, "shape", "");
        if (shape.isEmpty()) return;
        int x1 = intOr(stepObj, "x1", 0), y1 = intOr(stepObj, "y1", 0), z1 = intOr(stepObj, "z1", 0);
        int x2 = stepObj.has("x2") ? intOr(stepObj, "x2", x1) : x1;
        int y2 = stepObj.has("y2") ? intOr(stepObj, "y2", y1) : y1;
        int z2 = stepObj.has("z2") ? intOr(stepObj, "z2", z1) : z1;
        if (shape.equals("clear")) {
            int cX1 = Math.min(x1, x2), cZ1 = Math.min(z1, z2);
            int cX2 = Math.max(x1, x2), cZ2 = Math.max(z1, z2);
            int cY = stepObj.has("y1") ? y1 : intOr(stepObj, "y", 0);
            offsets.add(new int[]{cX1, cY, cZ1});
            ids.add("#CLEAR#");
            offsets.add(new int[]{cX2, cY, cZ2});
            ids.add("#CLEAR#");
            return;
        }
        String id = str(stepObj, "block", "");
        if (id.isBlank()) id = str(stepObj, "id", "");
        if (id.isBlank()) {
            JsonElement be = stepObj.get("blocks");
            if (be != null && be.isJsonPrimitive()) id = be.getAsString();
        }
        if (id.isBlank()) {
            throw new IllegalArgumentException("E_NO_MATERIAL: shape=" + shape + " 步骤缺材质键。"
                    + "请用 block 键指定材质 ID（如 \"block\":\"oak_planks\"）；"
                    + "精细放置请用 blocks 数组 [[x,y,z,\"id\"],...]");
        }
        if ((shape.equals("stairs") || shape.equals("spiral") || shape.equals("stairwell"))
                && !baseBlockId(id).endsWith("_stairs")) {
            throw new IllegalArgumentException("E_BAD_STAIR_MATERIAL: shape=" + shape
                    + " 的 block 必须是楼梯方块（ID 以 _stairs 结尾，如 quartz_stairs/oak_stairs），"
                    + "当前=" + id + "——用非楼梯方块（如 quartz_block）会生成实心柱、踩不出台阶！"
                    + "请换成对应楼梯方块。");
        }
        int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
        int minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);

        boolean pointShape = shape.equals("door") || shape.equals("ladder");
        if (!pointShape) {
            long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
            if (volume > MAX_SHAPE_BLOCKS) {
                throw new IllegalArgumentException(String.format(
                        "shape=%s 体积 %d 超过上限 %d（计算用包围盒 (%d,%d,%d)-(%d,%d,%d)）。"
                                + "请检查 x1/x2、y1/y2、z1/z2 是否都填了真实世界坐标，拆成多个小步骤（如分楼层、分墙）",
                        shape, volume, MAX_SHAPE_BLOCKS, minX, minY, minZ, maxX, maxY, maxZ));
            }
        }

        switch (shape) {
            case "fill" -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            offsets.add(new int[]{x, y, z});
                            ids.add(id);
                        }
                    }
                }
            }
            case "wall" -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        offsets.add(new int[]{x, y, minZ});
                        ids.add(id);
                        if (maxZ > minZ) {
                            offsets.add(new int[]{x, y, maxZ});
                            ids.add(id);
                        }
                    }
                    for (int z = minZ + 1; z < maxZ; z++) {
                        offsets.add(new int[]{minX, y, z});
                        ids.add(id);
                        if (maxX > minX) {
                            offsets.add(new int[]{maxX, y, z});
                            ids.add(id);
                        }
                    }
                }
            }
            case "box" -> {
                for (int y = minY; y <= maxY; y++) {
                    boolean isYEdge = (y == minY || y == maxY);
                    for (int x = minX; x <= maxX; x++) {
                        boolean isXEdge = (x == minX || x == maxX);
                        for (int z = minZ; z <= maxZ; z++) {
                            boolean isZEdge = (z == minZ || z == maxZ);
                            if (isYEdge || isXEdge || isZEdge) {
                                offsets.add(new int[]{x, y, z});
                                ids.add(id);
                            }
                        }
                    }
                }
            }
            case "stairs" -> {
                Set<Long> dug = new HashSet<>();
                int curX, curY, curZ;
                if (stepObj.has("path") && stepObj.get("path").isJsonArray()) {
                    JsonArray pathArr = stepObj.getAsJsonArray("path");
                    curX = 0; curY = 0; curZ = 0;
                    boolean firstSeg = true;
                    for (JsonElement segElem : pathArr) {
                        if (!segElem.isJsonObject()) continue;
                        JsonObject seg = segElem.getAsJsonObject();
                        String segFacing = str(seg, "facing", "north");
                        int segCount = Math.min(intOr(seg, "count", 5), 64);

                        if (firstSeg) {
                            curX = intOr(seg, "x", 0);
                            curY = intOr(seg, "y", 0);
                            curZ = intOr(seg, "z", 0);
                            firstSeg = false;
                            int[] endPos = generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                                    curX, curY, curZ, segFacing, segCount, id);
                            curX = endPos[0]; curY = endPos[1]; curZ = endPos[2];
                        } else {
                            int newDx = 0, newDz = 0;
                            switch (segFacing) {
                                case "north" -> newDz = -1;
                                case "south" -> newDz = 1;
                                case "east" -> newDx = 1;
                                case "west" -> newDx = -1;
                            }
                            int nextStartX = curX + newDx;
                            int nextStartY = curY + 1;
                            int nextStartZ = curZ + newDz;
                            int[] endPos = generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                                    nextStartX, nextStartY, nextStartZ, segFacing, segCount, id);
                            curX = endPos[0]; curY = endPos[1]; curZ = endPos[2];
                        }
                    }
                } else {
                    curX = intOr(stepObj, "x1", 0);
                    curY = intOr(stepObj, "y1", 0);
                    curZ = intOr(stepObj, "z1", 0);
                    String facing = str(stepObj, "facing", "north");
                    int count = Math.min(intOr(stepObj, "count", 5), 64);
                    if (stepObj.has("target_y") && stepObj.get("target_y").isJsonPrimitive()) {
                        int targetY = intOr(stepObj, "target_y", curY);
                        int aligned = targetY - curY + 1;
                        if (aligned < 1) {
                            throw new IllegalArgumentException("stairs target_y=" + targetY
                                    + " 低于起点 y1=" + curY + "，末级会在起点下方，方向反了");
                        } else if (aligned > 64) {
                            throw new IllegalArgumentException("stairs target_y=" + targetY
                                    + " 距起点 y1=" + curY + " 相差 " + (aligned - 1)
                                    + " 格，超过单段上限 64。请拆成多段 path 或分多层 build_plan。");
                        }
                        count = aligned;
                    }
                    generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                            curX, curY, curZ, facing, count, id);
                }
            }
            case "ladder" -> {
                String facing = str(stepObj, "facing", null);
                if (facing == null || facing.isBlank()) {
                    throw new IllegalArgumentException("ladder 必须传 facing（墙→梯子方向）。"
                            + "墙在北边(z-1)→facing=south；墙在南边(z+1)→facing=north；"
                            + "墙在东边(x+1)→facing=west；墙在西边(x-1)→facing=east。"
                            + "不传会导致整条梯子全朝北，模型贴反、玩家绕圈爬。");
                }
                int y1l = y1;
                int height;
                int topY;
                if (stepObj.has("target_y") && stepObj.get("target_y").isJsonPrimitive()) {
                    int targetY = intOr(stepObj, "target_y", y1l);
                    height = (targetY + 1) - y1l + 1;
                    topY = targetY + 1;
                    if (height < 1) {
                        throw new IllegalArgumentException("ladder target_y=" + targetY
                                + " 低于起点 y1=" + y1l + "，方向反了");
                    }
                } else {
                    height = Math.min(intOr(stepObj, "height", 10), 64);
                    topY = y1l + height - 1;
                }
                String ladderId = id + "[facing=" + facing + "]";
                int[] d = facingDelta(facingCode(facing));
                int wx = x1 - d[0], wz = z1 - d[1];
                String wallId = derivePlatformId(id);
                Set<Long> dug = new HashSet<>();
                for (int i = 0; i < height; i++) {
                    int y = y1l + i;
                    offsets.add(new int[]{x1, y, z1});
                    ids.add(ladderId);
                    offsets.add(new int[]{wx, y, wz});
                    ids.add(wallId);
                    digAir(airOffsets, airIds, dug, x1 + d[0], y, z1 + d[1]);
                    digAir(airOffsets, airIds, dug, x1 + d[0], y + 1, z1 + d[1]);
                }
                digAir(airOffsets, airIds, dug, x1, topY + 1, z1);
                digAir(airOffsets, airIds, dug, x1, topY + 2, z1);
            }
            case "spiral" -> {
                int cx = intOr(stepObj, "x", 0);
                int cz = intOr(stepObj, "z", 0);
                int startY = intOr(stepObj, "y", 0);
                int height = Math.min(intOr(stepObj, "height", 12), 64);
                if (height < 1) {
                    throw new IllegalArgumentException("spiral height 必须 >= 1，当前=" + height);
                }
                int[][] positions = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
                Set<Long> dug = new HashSet<>();
                List<int[]> stairSteps = new ArrayList<>();
                List<String> stairFacings = new ArrayList<>();
                for (int i = 0; i < height; i++) {
                    int y = startY + i;
                    int[] pos = positions[i % 4];
                    int sx = cx + pos[0];
                    int sz = cz + pos[1];
                    String facing = dirOf(pos[0] - positions[(i + 3) % 4][0],
                            pos[1] - positions[(i + 3) % 4][1]);
                    offsets.add(new int[]{sx, y, sz});
                    ids.add(id + "[facing=" + facing + "]");
                    digAir(airOffsets, airIds, dug, sx, y + 1, sz);
                    digAir(airOffsets, airIds, dug, sx, y + 2, sz);
                    digAir(airOffsets, airIds, dug, sx, y + 3, sz);
                    stairSteps.add(new int[]{sx, y, sz});
                    stairFacings.add(facing);
                }
                validateStairSequence(stairSteps, stairFacings, startY + height - 1, dug, "spiral");
            }
            case "stairwell" -> {
                int fromY = intOr(stepObj, "from_y", y1);
                int toY = intOr(stepObj, "to_y", fromY + 5);
                if (!stepObj.has("x1") || !stepObj.has("z1")) {
                    throw new IllegalArgumentException("stairwell 必须传 x1/z1（楼梯井起始角坐标）——"
                            + "它是语义 API 但需要定位：x1/z1 填楼梯井洞口一角，如 \"x1\":64,\"z1\":25；"
                            + "不传会默认 (0,0) 建到世界原点，必定被几何校验拦下。");
                }
                String style = str(stepObj, "style", "spiral");
                int inner = intOr(stepObj, "inner", 2);
                if (toY <= fromY) {
                    throw new IllegalArgumentException("stairwell to_y 必须 > from_y");
                }
                if (inner != 2 && inner != 3) {
                    throw new IllegalArgumentException("stairwell inner 只能 2 或 3");
                }
                Set<Long> dug = new HashSet<>();
                switch (style) {
                    case "spiral" -> {
                        int cx = x1, cy = fromY + 1, cz = z1;
                        int height = toY - fromY;
                        int[][] positions = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
                        List<int[]> stairSteps = new ArrayList<>();
                        List<String> stairFacings = new ArrayList<>();
                        for (int i = 0; i < height; i++) {
                            int y = cy + i;
                            int[] pos = positions[i % 4];
                            int sx = cx + pos[0], sz = cz + pos[1];
                            String fc = dirOf(pos[0] - positions[(i + 3) % 4][0],
                                    pos[1] - positions[(i + 3) % 4][1]);
                            offsets.add(new int[]{sx, y, sz});
                            ids.add(id + "[facing=" + fc + "]");
                            digAir(airOffsets, airIds, dug, sx, y + 1, sz);
                            digAir(airOffsets, airIds, dug, sx, y + 2, sz);
                            digAir(airOffsets, airIds, dug, sx, y + 3, sz);
                            stairSteps.add(new int[]{sx, y, sz});
                            stairFacings.add(fc);
                        }
                        validateStairSequence(stairSteps, stairFacings, toY, dug, "stairwell(spiral)");
                    }
                    case "switchback" -> {
                        int halfH = (toY - fromY) / 2;
                        if (halfH < 1) halfH = 1;
                        int[] endA = generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                                x1, fromY + 1, z1, "south", halfH, id);
                        int remain = toY - (endA[1]);
                        if (remain < 1) remain = 1;
                        generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                                endA[0], endA[1] + 1, endA[2], "north", remain, id);
                    }
                    default -> {
                        String swFacing = str(stepObj, "facing", null);
                        if (swFacing == null || swFacing.isBlank()) {
                            throw new IllegalArgumentException("stairwell style=straight 必须传 facing（上行方向）。"
                                    + "门在北墙(z 小)→楼梯应 facing=south 从门口往里上；"
                                    + "反着会让第2、3级台阶顶在门框上。");
                        }
                        generateStairSegment(offsets, ids, airOffsets, airIds, dug,
                                x1, fromY + 1, z1, swFacing, toY - fromY, id);
                    }
                }
            }
            case "door" -> {
                String doorFacing = str(stepObj, "facing", null);
                String hinge = str(stepObj, "hinge", null);
                StringBuilder idBuilder = new StringBuilder(id);
                if (doorFacing != null) {
                    idBuilder.append("[facing=").append(doorFacing);
                    if (hinge != null) idBuilder.append(",hinge=").append(hinge);
                    idBuilder.append("]");
                } else if (hinge != null) {
                    idBuilder.append("[hinge=").append(hinge).append("]");
                }
                String doorId = idBuilder.toString();
                offsets.add(new int[]{x1, y1, z1});
                ids.add(doorId);
                offsets.add(new int[]{x1, y1 + 1, z1});
                ids.add(doorId);
                if (doorFacing != null) {
                    int[] dd = facingDelta(facingCode(doorFacing));
                    int px = x1 - dd[0], pz = z1 - dd[1];
                    airOffsets.add(new int[]{px, y1, pz});
                    airIds.add("minecraft:air");
                    airOffsets.add(new int[]{px, y1 + 1, pz});
                    airIds.add("minecraft:air");
                }
            }
            case "floor" -> {
                int floorY = y1;
                int hx1 = intOr(stepObj, "hx1", Integer.MIN_VALUE);
                int hz1 = intOr(stepObj, "hz1", Integer.MIN_VALUE);
                int hx2 = intOr(stepObj, "hx2", Integer.MIN_VALUE);
                int hz2 = intOr(stepObj, "hz2", Integer.MIN_VALUE);
                int hMinX = Math.min(hx1, hx2), hMaxX = Math.max(hx1, hx2);
                int hMinZ = Math.min(hz1, hz2), hMaxZ = Math.max(hz1, hz2);
                boolean hasHole = (hx1 != Integer.MIN_VALUE && hz1 != Integer.MIN_VALUE
                        && hx2 != Integer.MIN_VALUE && hz2 != Integer.MIN_VALUE);
                if (hasHole) {
                    if (hMinX < minX + 1 || hMaxX > maxX - 1
                            || hMinZ < minZ + 1 || hMaxZ > maxZ - 1) {
                        throw new IllegalArgumentException(
                                "floor 洞口 [" + hMinX + "~" + hMaxX + ", "
                                        + hMinZ + "~" + hMaxZ + "] 压到外墙线（室内应严格在 ["
                                        + (minX + 1) + "~" + (maxX - 1) + ", "
                                        + (minZ + 1) + "~" + (maxZ - 1) + "]），"
                                        + "请把洞口缩进室内至少 1 格");
                    }
                    int holeSx = hMaxX - hMinX + 1, holeSz = hMaxZ - hMinZ + 1;
                    if (holeSx > 5 || holeSz > 5) {
                        throw new IllegalArgumentException(
                                "floor 洞口过大（" + holeSx + "×" + holeSz + "），每层楼板会留大掉落洞！"
                                        + "标准洞口：spiral 2×2；直线 stairs 3×3；L/U 型多段 stairs 5×5。"
                                        + "如确需大洞口（中庭/天井），请改用 fill 铺满楼板，再手动用 air 挖洞。");
                    }
                    if (holeSx == 4 || holeSz == 4) {
                        throw new IllegalArgumentException(
                                "floor 洞口 " + holeSx + "×" + holeSz + " 不对应任何楼梯类型，"
                                        + "只允许 2×2（spiral）/ 3×3（直线 stairs）/ 5×5（L/U 多段 stairs）。");
                    }
                }
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        if (hasHole && x >= hMinX && x <= hMaxX && z >= hMinZ && z <= hMaxZ) continue;
                        offsets.add(new int[]{x, floorY, z});
                        ids.add(id);
                    }
                }
            }
            default -> {
            }
        }
    }

    static List<String> parseBlocksArray(JsonObject obj, List<int[]> offsets, List<String> ids) {
        if (!obj.has("blocks") || !obj.get("blocks").isJsonArray()) return new ArrayList<>();
        JsonArray arr = obj.getAsJsonArray("blocks");
        for (JsonElement e : arr) {
            try {
                if (!e.isJsonArray()) continue;
                JsonArray b = e.getAsJsonArray();
                if (b.size() < 4) continue;
                int dx = b.get(0).getAsInt();
                int dy = b.get(1).getAsInt();
                int dz = b.get(2).getAsInt();
                String id = b.get(3).getAsString();
                if (id == null || id.isBlank()) continue;
                offsets.add(new int[]{dx, dy, dz});
                ids.add(id);
            } catch (Exception ignored) {
            }
        }
        return scanRawStairRun(offsets, ids);
    }

    private static List<String> scanRawStairRun(List<int[]> offsets, List<String> ids) {
        List<String> warns = new ArrayList<>();
        if (offsets == null || offsets.size() < 2) return warns;
        List<int[]> blocks = new ArrayList<>();
        List<String> facings = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String raw = ids.get(i);
            if (raw.indexOf("_stairs") < 0) continue;
            int br = raw.indexOf('[');
            if (br < 0) continue;
            String props = raw.substring(br + 1);
            if (props.endsWith("]")) props = props.substring(0, props.length() - 1);
            String fc = null;
            for (String part : props.split(",")) {
                String t = part.trim();
                if (t.startsWith("facing=")) { fc = t.substring(7); break; }
            }
            if (fc == null || facingCode(fc) < 0) continue;
            int[] p = offsets.get(i);
            blocks.add(new int[]{p[0], p[1], p[2]});
            facings.add(fc);
        }
        if (blocks.size() < 2) return warns;
        Integer[] order = new Integer[blocks.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, Comparator.comparingInt(i -> blocks.get(i)[1]));
        int start = 0;
        for (int i = 1; i <= order.length; i++) {
            boolean end = i == order.length;
            if (!end) {
                int[] prev = blocks.get(order[i - 1]);
                int[] cur = blocks.get(order[i]);
                boolean contiguous = cur[1] - prev[1] == 1
                        && Math.abs(cur[0] - prev[0]) + Math.abs(cur[2] - prev[2]) == 1;
                if (contiguous) continue;
            }
            int runLen = i - start;
            if (runLen >= 2) {
                List<String> segWarns = new ArrayList<>();
                for (int k = start + 1; k < i; k++) {
                    int[] prev = blocks.get(order[k - 1]);
                    int[] cur = blocks.get(order[k]);
                    String expect = dirOf(cur[0] - prev[0], cur[2] - prev[2]);
                    String got = facings.get(order[k]);
                    if (!expect.equals(got)) {
                        segWarns.add("第 " + (k - start + 1) + " 级 (" + cur[0] + "," + cur[1] + "," + cur[2]
                                + ") facing=" + got + " 与行进方向 " + expect + " 不符");
                    }
                }
                if (!segWarns.isEmpty()) {
                    int[] a = blocks.get(order[start]);
                    int[] b = blocks.get(order[i - 1]);
                    warns.add("[stairs 软检] 手写 blocks 中有一段 " + runLen + " 级楼梯连跑（从 ("
                            + a[0] + "," + a[1] + "," + a[2] + ") 到 (" + b[0] + "," + b[1] + "," + b[2]
                            + ")）：" + String.join("；", segWarns)
                            + "。facing=实心半格朝向=上行方向（矮半格在踩上来的那侧），请修正后再发。");
                }
            }
            start = i;
        }
        return warns;
    }

    private static String str(JsonObject o, String k, String d) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : d;
    }

    private static int intOr(JsonObject o, String k, int d) {
        try { return o.has(k) ? o.get(k).getAsInt() : d; } catch (Exception e) { return d; }
    }

    private static String baseBlockId(String raw) {
        String s = raw == null ? "" : raw;
        int br = s.indexOf('[');
        if (br >= 0) s = s.substring(0, br);
        if (s.startsWith("minecraft:")) s = s.substring("minecraft:".length());
        return s.trim();
    }

    static int facingCode(String f) {
        return switch (f) {
            case "north" -> 0;
            case "south" -> 1;
            case "east" -> 2;
            case "west" -> 3;
            default -> -1;
        };
    }

    static int[] facingDelta(int code) {
        return switch (code) {
            case 0 -> new int[]{0, -1};
            case 1 -> new int[]{0, 1};
            case 2 -> new int[]{1, 0};
            case 3 -> new int[]{-1, 0};
            default -> new int[]{0, 0};
        };
    }

    static String dirOf(int dx, int dz) {
        if (dz < 0) return "north";
        if (dz > 0) return "south";
        return dx > 0 ? "east" : "west";
    }

    private static void validateStairSequence(List<int[]> steps, List<String> facings,
                                              int targetTopY, Set<Long> dug, String what) {
        if (steps.isEmpty()) {
            throw new IllegalArgumentException(what + " 台阶序列为空");
        }
        if (steps.size() != facings.size()) {
            throw new IllegalArgumentException(what + " 台阶数(" + steps.size() + ")与 facing 数("
                    + facings.size() + ")不一致");
        }
        for (int i = 1; i < steps.size(); i++) {
            int[] p = steps.get(i), q = steps.get(i - 1);
            int dx = p[0] - q[0], dz = p[2] - q[2], dy = p[1] - q[1];
            if (Math.abs(dx) + Math.abs(dz) != 1) {
                throw new IllegalArgumentException(what + " step[" + i + "] 与上一级不正交相邻"
                        + "（dx=" + dx + " dz=" + dz + "，必须 |dx|+|dz|==1，禁止对角/并排——玩家会掉下去）");
            }
            if (dy != 1) {
                throw new IllegalArgumentException(what + " step[" + i + "] Y 跳变=" + dy
                        + "（必须逐级 +1，不许并级/跳级）");
            }
            String expect = dirOf(dx, dz);
            if (!expect.equals(facings.get(i))) {
                throw new IllegalArgumentException(what + " step[" + i + "] facing=" + facings.get(i)
                        + " 但行进方向=" + expect + "（E_STAIR_FACING_MISMATCH：楼梯朝向整体反了 180°）");
            }
        }
        int lastY = steps.get(steps.size() - 1)[1];
        if (lastY != targetTopY) {
            throw new IllegalArgumentException(what + " 末级 Y=" + lastY + " 未对齐目标楼板 Y=" + targetTopY
                    + "（差 " + (targetTopY - lastY) + " 格，顶部接不上或插进楼板）");
        }
        if (dug != null) {
            for (int i = 0; i < steps.size(); i++) {
                int[] s = steps.get(i);
                for (int o = 1; o <= 3; o++) {
                    if (!dug.contains(BlockPos.asLong(s[0], s[1] + o, s[2]))) {
                        throw new IllegalArgumentException(what + " step[" + i + "] 上方 " + o
                                + " 格 (" + s[0] + "," + (s[1] + o) + "," + s[2] + ") 未在净空集合内（会撞头）");
                    }
                }
            }
        }
    }

    static String geomErrorCode(String msg) {
        if (msg == null) return "GENERIC";
        if (msg.contains("体积")) return "VOLUME";
        if (msg.contains("洞口") || msg.contains("掉落缝")) return "HOLE";
        if (msg.contains("facing") || msg.contains("方向")) return "FACING";
        if (msg.contains("target_y") || msg.contains("低于起点")) return "ALIGN";
        if (msg.contains("门") || msg.contains("净空")) return "DOOR";
        if (msg.contains("height") || msg.contains("层级")) return "HEIGHT";
        return "GENERIC";
    }

    private static String derivePlatformId(String stairId) {
        String base = stairId.split("\\[")[0];
        if (base.endsWith("_stairs")) {
            String material = base.substring(0, base.length() - 7);
            if (material.equals("oak") || material.equals("spruce") || material.equals("birch")
                    || material.equals("jungle") || material.equals("acacia")
                    || material.equals("dark_oak") || material.equals("mangrove")
                    || material.equals("cherry") || material.equals("bamboo")
                    || material.equals("crimson") || material.equals("warped")) {
                return material + "_planks";
            }
            if (material.equals("stone_brick")) return "stone_bricks";
            if (material.equals("nether_brick")) return "nether_bricks";
            if (material.equals("red_sandstone")) return "red_sandstone";
            if (material.equals("sandstone")) return "sandstone";
            if (material.equals("quartz")) return "quartz_block";
            if (material.equals("purpur")) return "purpur_block";
            if (material.equals("prismarine")) return "prismarine";
            if (material.equals("dark_prismarine")) return "dark_prismarine";
            if (material.equals("deepslate_brick")) return "deepslate_bricks";
            return material.isEmpty() ? "stone" : material;
        }
        return "stone";
    }

    private static int[] generateStairSegment(List<int[]> offsets, List<String> ids,
                                              List<int[]> airOffsets, List<String> airIds,
                                              Set<Long> dug,
                                              int startX, int startY, int startZ,
                                              String facing, int count,
                                              String stairId) {
        int dx = 0, dz = 0;
        switch (facing) {
            case "north" -> dz = -1;
            case "south" -> dz = 1;
            case "east" -> dx = 1;
            case "west" -> dx = -1;
        }
        String fullStairId = stairId + "[facing=" + facing + "]";
        String solidId = derivePlatformId(stairId);
        int lastX = startX, lastY = startY, lastZ = startZ;
        List<int[]> stairSteps = new ArrayList<>();
        List<String> stairFacings = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int sx = startX + dx * i;
            int sy = startY + i;
            int sz = startZ + dz * i;
            offsets.add(new int[]{sx, sy, sz});
            ids.add(fullStairId);
            offsets.add(new int[]{sx, sy - 1, sz});
            ids.add(solidId);
            digAir(airOffsets, airIds, dug, sx, sy + 1, sz);
            digAir(airOffsets, airIds, dug, sx, sy + 2, sz);
            digAir(airOffsets, airIds, dug, sx, sy + 3, sz);
            stairSteps.add(new int[]{sx, sy, sz});
            stairFacings.add(facing);
            lastX = sx; lastY = sy; lastZ = sz;
        }
        validateStairSequence(stairSteps, stairFacings, startY + count - 1, dug, "stairs(" + facing + ")");
        int landX = lastX + dx;
        int landY = lastY;
        int landZ = lastZ + dz;
        offsets.add(new int[]{landX, landY, landZ});
        ids.add(solidId);
        digAir(airOffsets, airIds, dug, landX, landY + 1, landZ);
        digAir(airOffsets, airIds, dug, landX, landY + 2, landZ);
        digAir(airOffsets, airIds, dug, landX, landY + 3, landZ);
        return new int[]{landX, landY, landZ};
    }

    private static void digAir(List<int[]> airOffsets, List<String> airIds,
                               Set<Long> dug, int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        if (dug.add(key)) {
            airOffsets.add(new int[]{x, y, z});
            airIds.add("air");
        }
    }
}
