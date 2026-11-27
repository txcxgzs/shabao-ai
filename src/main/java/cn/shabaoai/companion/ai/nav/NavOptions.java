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
 * 寻路策略配置：显式区分“日常散步不改地形”与“赶路/建造允许免费搭桥垫脚”。
 */
public final class NavOptions {

    public final boolean allowDoors;
    public final boolean allowClimb;
    public final boolean allowParkour;
    public final boolean allowSwim;
    public final boolean allowBridge;
    public final boolean allowBreakSoft;
    public final int maxNodes;
    public final int arrivalRadiusSq;

    public NavOptions(boolean allowDoors,
                      boolean allowClimb,
                      boolean allowParkour,
                      boolean allowSwim,
                      boolean allowBridge,
                      boolean allowBreakSoft,
                      int maxNodes,
                      int arrivalRadiusSq) {
        this.allowDoors = allowDoors;
        this.allowClimb = allowClimb;
        this.allowParkour = allowParkour;
        this.allowSwim = allowSwim;
        this.allowBridge = allowBridge;
        this.allowBreakSoft = allowBreakSoft;
        this.maxNodes = Math.max(200, maxNodes);
        this.arrivalRadiusSq = Math.max(0, arrivalRadiusSq);
    }

    /** 日常跟随策略：支持开门、爬梯子、1~2 格跨沟、游泳，但绝不在院子里乱搭桥/拆方块 */
    public static NavOptions followDefaults() {
        return new NavOptions(true, true, true, true, false, false, 2400, 2);
    }

    /** 明确赶路 / 建造前往策略：精准到达目标格，全部通过动作开启，含免费临时搭桥与轻度清叶除草 */
    public static NavOptions travelDefaults() {
        return new NavOptions(true, true, true, true, true, true, 3200, 1);
    }
}
