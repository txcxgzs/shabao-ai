/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.nav;

/**
 * 寻路只读世界抽象（零 Minecraft 依赖，支持离线单元测试直接跑通几何边界）。
 */
public interface NavWorld {

    int CELL_PASSABLE = 0;
    int CELL_SOLID = 1;
    int CELL_DOOR_CLOSED = 2;
    int CELL_CLIMBABLE = 3;
    int CELL_WATER = 4;
    int CELL_HAZARD = 5;
    int CELL_SOFT_BLOCKING = 6;

    boolean isLoaded(int x, int y, int z);

    int cellType(int x, int y, int z);

    /**
     * 计算站立于方块柱 (x, y, z) 时的真实世界落脚顶面 Y。
     * 若脚下悬空或不可站立（如纯空气/液体/火），返回 {@code Double.NaN}。
     */
    double floorHeight(int x, int y, int z);

    /**
     * 判断以脚高 {@code feetY} 站立在 (x, z) 柱时，身体盒（约 0.6×1.8）是否满足头顶与躯干净空。
     *
     * @param allowDoors     是否把木门/栅栏门视作可通过
     * @param allowBreakSoft 是否允许把树叶/杂草等脆性障碍视作待清理通过
     */
    boolean hasClearance(int x, double feetY, int z, boolean allowDoors, boolean allowBreakSoft);

    default double stepHeight() {
        return 0.6;
    }

    default int minY() {
        return -64;
    }

    default int maxY() {
        return 320;
    }
}
