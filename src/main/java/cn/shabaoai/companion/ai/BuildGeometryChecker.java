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

import com.google.gson.JsonParser;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.HorizontalFacingBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.LanternBlock;
import net.minecraft.block.WallTorchBlock;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 建造计划与方块放置的几何自检、床配对补全、附着物支撑校验及结构化结果辅助。
 */
final class BuildGeometryChecker {

    private BuildGeometryChecker() {}

    /**
     * 【修O】门通行自检：扫描 build_plan 里的门，模拟门外→门内双向通行。
     */
    static String checkDoorPassability(ServerWorld world, List<AgentAction.BuildStep> steps) {
        Map<Long, Direction> doors = new HashMap<>();
        for (AgentAction.BuildStep s : steps) {
            List<int[]> offs = s.offsets();
            List<String> ids = s.blockIds();
            if (offs == null || ids == null) continue;
            for (int i = 0; i < offs.size() && i < ids.size(); i++) {
                String id = ids.get(i);
                if (id == null) continue;
                BlockState st = BlockCodec.parse(id);
                if (st == null || !(st.getBlock() instanceof DoorBlock)) continue;
                int[] o = offs.get(i);
                long key = BlockPos.asLong(o[0], o[1], o[2]);
                if (doors.containsKey(key)) continue;
                Direction f = st.contains(HorizontalFacingBlock.FACING)
                        ? st.get(HorizontalFacingBlock.FACING)
                        : Direction.NORTH;
                doors.put(key, f);
            }
        }
        if (doors.isEmpty()) return null;
        List<long[]> bottoms = new ArrayList<>();
        for (var e : doors.entrySet()) {
            BlockPos p = BlockPos.fromLong(e.getKey());
            if (!doors.containsKey(BlockPos.asLong(p.getX(), p.getY() - 1, p.getZ()))) {
                bottoms.add(new long[]{p.getX(), p.getY(), p.getZ(), e.getValue().getId()});
            }
        }
        List<String> issues = new ArrayList<>();
        for (long[] d : bottoms) {
            int dx = (int) d[0], dy = (int) d[1], dz = (int) d[2];
            Direction f = Direction.byId((int) d[3]);
            BlockPos doorBottom = new BlockPos(dx, dy, dz);
            if (!(world.getBlockState(doorBottom).getBlock() instanceof DoorBlock)
                    || !(world.getBlockState(doorBottom.up()).getBlock() instanceof DoorBlock)) {
                issues.add("门 (" + dx + "," + dy + "," + dz + ") 两格不完整——可能被后续方块覆盖或替换");
                continue;
            }
            int outsideX = dx - f.getOffsetX(), outsideZ = dz - f.getOffsetZ();
            int outsideY = findGroundY(world, outsideX, dy - 1, outsideZ);
            int diff = 0;
            if (outsideY != Integer.MIN_VALUE) {
                diff = dy - outsideY;
                if (diff > 0) {
                    issues.add("门 (" + dx + "," + dy + "," + dz + ") 门内地面比门外高 " + diff
                            + " 格（门槛 y=" + dy + "，门外地面 y=" + outsideY + "），进不去——"
                            + "把室内地板/门槛降到与门外地面同高，或用楼梯/台阶过渡");
                }
            }
            if (diff > 0 && !world.getBlockState(new BlockPos(dx, dy + 2, dz)).isAir()) {
                issues.add("门 (" + dx + "," + dy + "," + dz + ") 门上方 (" + dx + "," + (dy + 2)
                        + "," + dz + ") 是 " + idOf(world.getBlockState(new BlockPos(dx, dy + 2, dz)))
                        + "，需要跳跃进门但门洞高度不足——把门洞上方留空（3 格高），"
                        + "或先消除门内外高差再走平路");
            }
        }
        return issues.isEmpty() ? null : "门通行检查：\n- " + String.join("\n- ", issues);
    }

    private static int findGroundY(ServerWorld world, int x, int y, int z) {
        for (int gy = y; gy > y - 6; gy--) {
            BlockState s = world.getBlockState(new BlockPos(x, gy, z));
            if (!s.isAir() && !s.isReplaceable()) return gy + 1;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * 【修H】build_plan 步骤集内容哈希：拼 name + 全部方块坐标/ID 的内容字符串取 hashCode。
     */
    static String stepsHash(List<AgentAction.BuildStep> steps) {
        StringBuilder sb = new StringBuilder();
        for (AgentAction.BuildStep s : steps) {
            sb.append(s.name()).append('|');
            List<int[]> offs = s.offsets();
            List<String> ids = s.blockIds();
            if (offs != null) {
                for (int i = 0; i < offs.size(); i++) {
                    int[] o = offs.get(i);
                    sb.append(o[0]).append(',').append(o[1]).append(',').append(o[2]).append(':')
                            .append(ids != null && i < ids.size() ? ids.get(i) : "?").append(';');
                }
            }
        }
        return Integer.toHexString(sb.toString().hashCode());
    }

    static String mostFrequentBlock(List<String> blockIds) {
        if (blockIds == null || blockIds.isEmpty()) return "?";
        if (blockIds.contains("#CLEAR#")) return "clear";
        for (String id : blockIds) {
            if (id != null && id.contains("_stairs")) {
                return id.replace("minecraft:", "").split("\\[")[0];
            }
        }
        Map<String, Integer> freq = new HashMap<>();
        for (String id : blockIds) {
            String b = id == null ? "?" : id.replace("minecraft:", "");
            if (b.equals("air")) continue;
            freq.merge(b, 1, Integer::sum);
        }
        if (freq.isEmpty()) return "air";
        return freq.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey).orElse("?");
    }

    static List<String> detectFurnitureOnFloor(List<AgentAction.BuildStep> steps) {
        List<String> warnings = new ArrayList<>();
        if (steps == null || steps.isEmpty()) return warnings;
        Map<Integer, int[]> layerStat = new HashMap<>();
        for (var s : steps) {
            List<int[]> offs = s.offsets();
            List<String> bids = s.blockIds();
            if (offs == null) continue;
            for (int i = 0; i < offs.size() && i < (bids == null ? 0 : bids.size()); i++) {
                String id = bids.get(i);
                if (id == null || id.isBlank() || id.equals("air") || id.equals("minecraft:air")
                        || id.equals("#CLEAR#")) continue;
                if (isDecorLike(id)) continue;
                int[] c = offs.get(i);
                int[] st = layerStat.computeIfAbsent(c[1], k -> new int[]{0, c[0], c[0], c[2], c[2]});
                st[0]++;
                st[1] = Math.min(st[1], c[0]); st[2] = Math.max(st[2], c[0]);
                st[3] = Math.min(st[3], c[2]); st[4] = Math.max(st[4], c[2]);
            }
        }
        Set<Integer> floorYs = new HashSet<>();
        for (var e : layerStat.entrySet()) {
            int[] st = e.getValue();
            if (st[0] < 20) continue;
            int area = (st[2] - st[1] + 1) * (st[4] - st[3] + 1);
            if (area <= 0) continue;
            if ((double) st[0] / area >= 0.7) floorYs.add(e.getKey());
        }
        if (floorYs.isEmpty()) return warnings;
        for (var s : steps) {
            String stepName = (s.name() == null || s.name().isBlank()) ? "build_plan" : s.name();
            List<int[]> offs = s.offsets();
            List<String> bids = s.blockIds();
            if (offs == null) continue;
            for (int i = 0; i < offs.size() && i < (bids == null ? 0 : bids.size()); i++) {
                int[] c = offs.get(i);
                String id = bids.get(i);
                if (id == null || !isDecorLike(id)) continue;
                if (floorYs.contains(c[1])) {
                    warnings.add("step「" + stepName + "」的 " + id + "@(" + c[0] + "," + c[1] + "," + c[2]
                            + ") 落在楼板层 y=" + c[1] + "：家具/装饰应放楼板【上面一层】y=" + (c[1] + 1)
                            + "（即环境快照的 furniture_y，与门同层），否则会嵌进地板。"
                            + "本次已按你的原样放置（迁就地板）；若同意上移，请下一步用 place 把这些家具重放到 y="
                            + (c[1] + 1) + "。");
                }
            }
        }
        return warnings;
    }

    private static boolean isDecorLike(String id) {
        if (id == null) return false;
        String i = id.toLowerCase();
        return i.contains("carpet") || i.contains("bed") || i.contains("crafting_table")
                || i.contains("furnace") || i.contains("chest") || i.contains("barrel")
                || i.contains("bookshelf") || i.contains("torch") || i.contains("lantern")
                || i.contains("flower_pot") || i.contains("poppy") || i.contains("dandelion")
                || i.contains("rose_bush") || i.contains("allium") || i.contains("cornflower")
                || i.contains("lily") || i.contains("tulip") || i.contains("orchid")
                || i.contains("azalea") || i.contains("bamboo") || i.contains("sugar_cane");
    }

    static Set<Long> collectWallGrid(List<AgentAction.BuildStep> steps) {
        Set<Long> grid = new HashSet<>();
        if (steps == null || steps.isEmpty()) return grid;
        for (var s : steps) {
            List<int[]> offs = s.offsets();
            List<String> ids = s.blockIds();
            if (offs == null || offs.isEmpty() || ids == null) continue;
            if (ids.contains("#CLEAR#")) continue;
            boolean allFurniture = true;
            for (String id : ids) {
                if (id == null || !isFurnitureBlock(id)) { allFurniture = false; break; }
            }
            if (allFurniture) continue;
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            for (int[] o : offs) {
                minX = Math.min(minX, o[0]); maxX = Math.max(maxX, o[0]);
                minZ = Math.min(minZ, o[2]); maxZ = Math.max(maxZ, o[2]);
            }
            if (minX == maxX && minZ == maxZ) continue;
            boolean allOnBoundary = true;
            for (int[] o : offs) {
                if (o[0] != minX && o[0] != maxX && o[2] != minZ && o[2] != maxZ) {
                    allOnBoundary = false;
                    break;
                }
            }
            if (!allOnBoundary) continue;
            for (int[] o : offs) grid.add(BlockPos.asLong(o[0], o[1], o[2]));
        }
        return grid;
    }

    static boolean isFurnitureBlock(String id) {
        if (id == null) return false;
        String i = id.toLowerCase();
        return i.contains("chest") || i.contains("bed") || i.contains("crafting_table")
                || i.contains("furnace") || i.contains("smoker") || i.contains("blast_furnace")
                || i.contains("barrel") || i.contains("bookshelf") || i.contains("lectern")
                || i.contains("anvil") || i.contains("enchanting_table") || i.contains("brewing_stand")
                || i.contains("flower_pot") || i.contains("torch") || i.contains("lantern")
                || i.contains("painting") || i.contains("item_frame") || i.contains("sign")
                || i.contains("candle");
    }

    static void expandBeds(List<int[]> offsets, List<String> ids) {
        if (offsets == null || ids == null || offsets.isEmpty()) return;
        int n = Math.min(offsets.size(), ids.size());
        Map<Long, String> partAt = new HashMap<>();
        for (int i = 0; i < n; i++) {
            if (!isBedBlock(ids.get(i))) continue;
            int[] o = offsets.get(i);
            partAt.put(BlockPos.asLong(o[0], o[1], o[2]), extractRawProp(ids.get(i), "part"));
        }
        List<int[]> addOffsets = new ArrayList<>();
        List<String> addIds = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String id = ids.get(i);
            if (!isBedBlock(id)) continue;
            int[] o = offsets.get(i);
            String part = partAt.get(BlockPos.asLong(o[0], o[1], o[2]));
            boolean isHead = "head".equalsIgnoreCase(part);
            String facing = extractRawProp(id, "facing");
            if (facing == null || facing.isBlank()) facing = "north";
            int dx = 0, dz = 0;
            switch (facing) {
                case "south" -> dz = 1;
                case "north" -> dz = -1;
                case "east" -> dx = 1;
                case "west" -> dx = -1;
            }
            int needDx = isHead ? -dx : dx;
            int needDz = isHead ? -dz : dz;
            long need = BlockPos.asLong(o[0] + needDx, o[1], o[2] + needDz);
            if (partAt.containsKey(need)) continue;
            String base = id;
            int br = base.indexOf('[');
            if (br >= 0) base = base.substring(0, br);
            if (base.startsWith("minecraft:")) base = base.substring("minecraft:".length());
            addOffsets.add(new int[]{o[0] + needDx, o[1], o[2] + needDz});
            addIds.add(base + "[facing=" + facing + ",part=" + (isHead ? "foot" : "head") + "]");
        }
        if (!addOffsets.isEmpty()) {
            offsets.addAll(addOffsets);
            ids.addAll(addIds);
        }
    }

    static List<String> checkBedPairs(List<AgentAction.BuildStep> steps) {
        List<String> warnings = new ArrayList<>();
        if (steps == null || steps.isEmpty()) return warnings;
        Map<Long, String[]> beds = new HashMap<>();
        for (var s : steps) {
            List<int[]> offs = s.offsets();
            List<String> ids = s.blockIds();
            if (offs == null || ids == null) continue;
            for (int i = 0; i < offs.size() && i < ids.size(); i++) {
                String id = ids.get(i);
                if (!isBedBlock(id)) continue;
                int[] o = offs.get(i);
                beds.put(BlockPos.asLong(o[0], o[1], o[2]),
                        new String[]{id, extractRawProp(id, "part"), extractRawProp(id, "facing")});
            }
        }
        if (beds.isEmpty()) return warnings;
        if (beds.size() >= 2) {
            Set<Long> paired = new HashSet<>();
            for (var e : beds.entrySet()) {
                BlockPos p = BlockPos.fromLong(e.getKey());
                String part = e.getValue()[1];
                String facing = e.getValue()[2];
                boolean isHead = "head".equalsIgnoreCase(part);
                int dx = 0, dz = 0;
                if ("south".equals(facing)) dz = 1;
                else if ("north".equals(facing)) dz = -1;
                else if ("east".equals(facing)) dx = 1;
                else if ("west".equals(facing)) dx = -1;
                int needDx = isHead ? -dx : dx;
                int needDz = isHead ? -dz : dz;
                long expect = BlockPos.asLong(p.getX() + needDx, p.getY(), p.getZ() + needDz);
                if (beds.containsKey(expect)) {
                    String expectPart = beds.get(expect)[1];
                    boolean expectIsHead = "head".equalsIgnoreCase(expectPart);
                    if (expectIsHead != isHead) {
                        paired.add(e.getKey());
                        paired.add(expect);
                        continue;
                    }
                }
                boolean anyNeighbor = false;
                for (Direction d : Direction.Type.HORIZONTAL) {
                    long nk = BlockPos.asLong(p.getX() + d.getOffsetX(), p.getY(), p.getZ() + d.getOffsetZ());
                    if (beds.containsKey(nk)) {
                        anyNeighbor = true;
                        break;
                    }
                }
                if (anyNeighbor) {
                    warnings.add("床 @(" + p.getX() + "," + p.getY() + "," + p.getZ() + ") 两个半块排列与 facing 不符："
                            + "facing=" + (facing == null ? "未写" : facing) + " 时 foot 应在 head 的 facing 反方向 1 格"
                            + "（如 facing=south → head 在南、foot 在北），当前朝向错乱。"
                            + "也可以只写一个坐标（如 \"red_bed[facing=south]\"）让框架自动补齐另一半");
                } else if (!paired.contains(e.getKey())) {
                    warnings.add("床 @(" + p.getX() + "," + p.getY() + "," + p.getZ() + ") 只有一半（缺配对半块，"
                            + "也可只写一个坐标让框架自动补齐）");
                }
            }
        }
        return warnings;
    }

    private static boolean isBedBlock(String id) {
        if (id == null) return false;
        BlockState st = BlockCodec.parse(id);
        return st != null && st.getBlock() instanceof BedBlock;
    }

    private static String extractRawProp(String id, String prop) {
        if (id == null) return null;
        int b = id.indexOf('[');
        if (b < 0) return null;
        int close = id.indexOf(']', b);
        String props = close > b ? id.substring(b + 1, close) : id.substring(b + 1);
        for (String pair : props.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).trim().equals(prop)) {
                return pair.substring(eq + 1).trim();
            }
        }
        return null;
    }

    static int parsePlacedCount(String result) {
        if (result == null || !result.startsWith("{")) return 0;
        try {
            return JsonParser.parseString(result)
                    .getAsJsonObject().get("placed").getAsInt();
        } catch (Exception ignored) {
            return 0;
        }
    }

    static boolean isAttachmentDecoration(String blockId) {
        String b = blockId == null ? "" : blockId.replace("minecraft:", "");
        return switch (b) {
            case "torch", "soul_torch", "redstone_torch",
                 "lantern", "soul_lantern",
                 "stone_pressure_plate", "heavy_weighted_pressure_plate",
                 "light_weighted_pressure_plate", "oak_pressure_plate", "spruce_pressure_plate",
                 "birch_pressure_plate", "jungle_pressure_plate", "acacia_pressure_plate",
                 "dark_oak_pressure_plate", "mangrove_pressure_plate", "cherry_pressure_plate",
                 "crimson_pressure_plate", "warped_pressure_plate", "polished_blackstone_pressure_plate",
                 "flower_pot", "ladder" -> true;
            default -> false;
        };
    }

    static String attachmentSupportIssue(ServerWorld world, String id,
                                         BlockState state, int x, int y, int z) {
        String b = id == null ? "" : id.replace("minecraft:", "");
        if (b.endsWith("wall_torch")) {
            Direction f = state.contains(WallTorchBlock.FACING)
                    ? state.get(WallTorchBlock.FACING) : null;
            if (f != null) {
                BlockPos sup = new BlockPos(x, y, z).offset(f.getOpposite());
                BlockState s = world.getBlockState(sup);
                if (!isSolidSupport(s)) {
                    return "(" + x + "," + y + "," + z + ") wall_torch 背后 ("
                            + sup.getX() + "," + sup.getY() + "," + sup.getZ() + ") 是 "
                            + idOf(s) + "，非实心支撑（玻璃/门/空气不行）——贴实心原木墙，或改立式火把放地板上";
                }
            }
        } else if (b.equals("ladder")) {
            Direction f = state.contains(LadderBlock.FACING)
                    ? state.get(LadderBlock.FACING) : null;
            if (f != null) {
                BlockPos sup = new BlockPos(x, y, z).offset(f.getOpposite());
                BlockState s = world.getBlockState(sup);
                if (!isSolidSupport(s)) {
                    return "(" + x + "," + y + "," + z + ") 梯子背后 (" + sup.getX() + ","
                            + sup.getY() + "," + sup.getZ() + ") 是 " + idOf(s)
                            + "，非实心支撑——梯子必须贴实心墙（原木/石砖）";
                }
            }
        } else if (b.equals("lantern") || b.equals("soul_lantern")) {
            if (state.contains(LanternBlock.HANGING) && state.get(LanternBlock.HANGING)) {
                BlockState sup = world.getBlockState(new BlockPos(x, y + 1, z));
                if (!isSolidSupport(sup)) {
                    return "(" + x + "," + y + "," + z + ") 挂式灯笼上方 (" + x + ","
                            + (y + 1) + "," + z + ") 是 " + idOf(sup) + "，非实心——挂不了天花板";
                }
            } else {
                BlockState below = world.getBlockState(new BlockPos(x, y - 1, z));
                if (!isSolidSupport(below)) {
                    return "(" + x + "," + y + "," + z + ") 灯笼下方 (" + x + "," + (y - 1)
                            + "," + z + ") 是 " + idOf(below) + "，非实心——放实心方块上";
                }
            }
        } else {
            BlockState below = world.getBlockState(new BlockPos(x, y - 1, z));
            if (!isSolidSupport(below)) {
                return "(" + x + "," + y + "," + z + ") " + b + " 下方 (" + x + "," + (y - 1)
                        + "," + z + ") 是 " + idOf(below) + "，非实心——改放实心地板/方块上";
            }
        }
        return null;
    }

    static boolean isSolidSupport(BlockState s) {
        return s != null && !s.isAir() && s.isOpaque();
    }

    static String idOf(BlockState s) {
        if (s == null || s.isAir()) return "air";
        var id = Registries.BLOCK.getId(s.getBlock());
        return id == null ? "?" : id.getPath();
    }

    static String shortBlockId(String id) {
        String s = id == null ? "" : id;
        int br = s.indexOf('[');
        if (br >= 0) s = s.substring(0, br);
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }
}
