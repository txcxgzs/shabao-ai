/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai;

/**
 * 自我中心二维语义字符地图渲染器（EgocentricGrid）。
 *
 * <p>把原始高度数字矩阵转为 LLM 一眼能看懂的紧凑拓扑栅格：
 * 北 (-Z) 在上，南 (+Z) 在下，西 (-X) 在左，东 (+X) 在右；中心玩家/参考点为 {@code @}。
 * 对所有可通行地面在危险方块 {@code !}（岩浆/火）周围执行 1 格安全缓冲膨胀 {@code x}。
 */
public final class EgocentricGrid {

    /** 高度未加载标记 */
    public static final int UNLOADED_Y = Integer.MIN_VALUE;

    /** 原始列地貌字符编码 */
    public static final char RAW_NORMAL = '.';
    public static final char RAW_BLOCKED = '#';
    public static final char RAW_WATER = '~';
    public static final char RAW_HAZARD = '!';
    public static final char RAW_TREE = 'T';
    public static final char RAW_UNLOADED = '?';

    public static final String LEGEND = "@=中心 .=平地 ^=升1格 ,=降1~2格 v=深坑/落差>=3 #=墙/高障碍 T=树木 ~=水 !=岩浆/火 x=岩浆1格警戒带 ?=未加载";

    private EgocentricGrid() {}

    /**
     * 渲染自我中心字符地图。
     *
     * @param centerX   中心世界 X
     * @param centerY   参考脚下地表 Y（用于计算相对落差）
     * @param centerZ   中心世界 Z
     * @param radius    半径 r（输出 (2r+1)x(2r+1)）
     * @param surfaceYs 行优先 [row=dz+r][col=dx+r] 最高实体/液体 Y；未加载传 {@link #UNLOADED_Y}
     * @param rawCells  行优先 [row=dz+r][col=dx+r] 原始地貌符号（使用 {@code RAW_*} 常量）
     * @return 多行自我中心语义地图文本
     */
    public static String render(int centerX, int centerY, int centerZ,
                                int radius, int[][] surfaceYs, char[][] rawCells) {
        int size = radius * 2 + 1;
        char[][] grid = new char[size][size];

        for (int rz = 0; rz < size; rz++) {
            for (int rx = 0; rx < size; rx++) {
                if (rx == radius && rz == radius) {
                    grid[rz][rx] = '@';
                    continue;
                }
                char raw = rawCells[rz][rx];
                int y = surfaceYs[rz][rx];
                if (raw == RAW_UNLOADED || y == UNLOADED_Y) {
                    grid[rz][rx] = '?';
                } else if (raw == RAW_HAZARD) {
                    grid[rz][rx] = '!';
                } else if (raw == RAW_WATER) {
                    grid[rz][rx] = '~';
                } else if (raw == RAW_TREE) {
                    grid[rz][rx] = 'T';
                } else if (raw == RAW_BLOCKED) {
                    grid[rz][rx] = '#';
                } else {
                    int dy = y - centerY;
                    if (dy >= 2) {
                        grid[rz][rx] = '#';
                    } else if (dy == 1) {
                        grid[rz][rx] = '^';
                    } else if (dy == 0) {
                        grid[rz][rx] = '.';
                    } else if (dy >= -2) {
                        grid[rz][rx] = ',';
                    } else {
                        grid[rz][rx] = 'v';
                    }
                }
            }
        }

        // 1 格危险膨胀：把岩浆/火 '!' 八邻域里的普通可行走格子升级为 'x' 警戒带
        char[][] inflated = new char[size][size];
        for (int rz = 0; rz < size; rz++) {
            System.arraycopy(grid[rz], 0, inflated[rz], 0, size);
        }
        for (int rz = 0; rz < size; rz++) {
            for (int rx = 0; rx < size; rx++) {
                if (grid[rz][rx] != '!') continue;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nz = rz + dz;
                        int nx = rx + dx;
                        if (nz < 0 || nz >= size || nx < 0 || nx >= size) continue;
                        char c = inflated[nz][nx];
                        if (c == '.' || c == '^' || c == ',') {
                            inflated[nz][nx] = 'x';
                        }
                    }
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("中心=(%d,%d,%d) 尺寸=%dx%d 朝向:北(-Z)上 南(+Z)下 西(-X)左 东(+X)右\n",
                centerX, centerY, centerZ, size, size));
        for (int rz = 0; rz < size; rz++) {
            sb.append(inflated[rz]);
            sb.append('\n');
        }
        sb.append("图例: ").append(LEGEND);
        return sb.toString();
    }
}
