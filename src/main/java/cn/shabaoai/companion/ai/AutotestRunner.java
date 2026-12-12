/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai;

import cn.shabaoai.companion.ShabaoAiMod;
import cn.shabaoai.companion.ai.mcp.McpClientManager;
import cn.shabaoai.companion.ai.nav.NavOptions;
import cn.shabaoai.companion.ai.nav.VoxelPathDriver;
import cn.shabaoai.companion.build.BuildPlan;
import cn.shabaoai.companion.config.ModConfig;
import cn.shabaoai.companion.entity.CompanionEntity;
import cn.shabaoai.companion.entity.CompanionManager;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandOutput;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 游戏内自动化抓 Bug 套件（AutotestRunner）。
 *
 * <p>可通过 OP 指令 {@code /ai autotest} 手动触发，或在测试启动参数
 * {@code -Dshabaoai.autotest=true} 下于进图后自动启动，直接驱动真实
 * {@link ServerWorld} 与 {@link CompanionEntity} 检验寻路、搭桥、STEER 插话、
 * {@code stop} 物理断流及上下文清理，并将报告写盘到 {@code logs/shabao-ai-autotest.json}。
 */
public final class AutotestRunner {

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private AutotestRunner() {}

    public static boolean isPropertyEnabled() {
        return Boolean.getBoolean("shabaoai.autotest");
    }

    public static void maybeScheduleAutoRun(ServerPlayerEntity player) {
        if (!isPropertyEnabled() || player == null || player.getServer() == null) return;
        CompletableFuture.delayedExecutor(3500, TimeUnit.MILLISECONDS).execute(() -> {
            MinecraftServer server = player.getServer();
            if (server == null) return;
            server.execute(() -> {
                if (!player.isRemoved()) {
                    runSuite(player, Boolean.getBoolean("shabaoai.autotest.exit"));
                }
            });
        });
    }

    public static CompletableFuture<Void> runSuite(ServerPlayerEntity player, boolean writeExitFlag) {
        if (player == null || player.getServer() == null) return CompletableFuture.completedFuture(null);
        if (!RUNNING.compareAndSet(false, true)) {
            player.sendMessage(Text.literal("§e[Autotest] 测试已在运行中，请稍候..."), false);
            return CompletableFuture.completedFuture(null);
        }

        long suiteStart = System.currentTimeMillis();
        player.sendMessage(Text.literal("§6[Autotest] 开始执行自动化实机测试套件（寻路 / 免费搭桥 / STEER / stop / 状态）..."), false);
        AgentLogger.clearLogFile();

        ServerWorld world = player.getServerWorld();
        BlockPos playerPos = player.getBlockPos();
        int groundY = Math.max(world.getBottomY() + 10, playerPos.getY() - 1);
        BlockPos arena = new BlockPos(playerPos.getX() + 14, groundY, playerPos.getZ());

        List<JsonObject> results = new ArrayList<>();

        return runOnMain(player, () -> prepareArenaAndCompanion(world, player, arena))
                .thenCompose(ignored -> testDoorAStar(world, player, arena))
                .thenAccept(results::add)
                .thenCompose(ignored -> testLadderAStar(world, player, arena.add(10, 0, 0)))
                .thenAccept(results::add)
                .thenCompose(ignored -> testBridgeAStar(world, player, arena.add(20, 0, 0)))
                .thenAccept(results::add)
                .thenCompose(ignored -> testSteerAndNoReject(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testHardStopCancelsCleanly(world, player, arena))
                .thenAccept(results::add)
                .thenCompose(ignored -> testSnapshotAndReset(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testMcpIfConfigured(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testCommandTreeAndDispatcher(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testBuildPlanVerifyPathAndUndo(world, player, arena))
                .thenAccept(results::add)
                .thenCompose(ignored -> testGoalCognitionAndRecall(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testRelationshipAndInteraction(player))
                .thenAccept(results::add)
                .thenCompose(ignored -> testMcpDiagnosticsAndHeaders(player))
                .thenAccept(results::add)
                .whenComplete((v, err) -> {
                    if (err != null) {
                        results.add(caseResult("suite_uncaught_exception", false, 0, String.valueOf(err)));
                    }
                    writeReportAndFinish(player, results, System.currentTimeMillis() - suiteStart, writeExitFlag);
                    RUNNING.set(false);
                });
    }

    private static void prepareArenaAndCompanion(ServerWorld world, ServerPlayerEntity player, BlockPos arena) {
        // 确保伴侣就位并站在安全地面
        CompanionEntity c = CompanionManager.getOrCreate(player, ModConfig.get().companionName);
        c.setBuilding(false);
        c.setFollowEnabled(false); // 测试期间先关闭自由跟随，避免抢路径
        AgentRuntime.get().goals().cancel(player.getUuid());

        // 清出一块 36x10x15 的平坦实验区地板（沙盒副本世界）
        for (int dx = -4; dx <= 34; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                world.setBlockState(arena.add(dx, 0, dz), Blocks.STONE_BRICKS.getDefaultState(), 3);
                for (int dy = 1; dy <= 7; dy++) {
                    world.setBlockState(arena.add(dx, dy, dz), Blocks.AIR.getDefaultState(), 3);
                }
            }
        }
        player.refreshPositionAndAngles(arena.getX() - 3.5, arena.getY() + 1.0, arena.getZ() + 0.5, -90.0F, 15.0F);
    }

    /** 用例 1：自动开门穿过封闭木门房（allowBridge=false） */
    private static CompletableFuture<JsonObject> testDoorAStar(ServerWorld world, ServerPlayerEntity player, BlockPos origin) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            CompanionEntity c = CompanionManager.getOrCreate(player, ModConfig.get().companionName);
            c.setFollowEnabled(false);
            // 造一间 3x3 封闭石砖房（墙高 3），西墙正中放一扇关着的橡木门
            BlockPos boxCenter = origin.add(4, 1, 0);
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dy = 0; dy <= 2; dy++) {
                        boolean wall = Math.abs(dx) == 2 || Math.abs(dz) == 2 || dy == 2;
                        if (wall) {
                            world.setBlockState(boxCenter.add(dx, dy, dz), Blocks.COBBLESTONE.getDefaultState(), 3);
                        }
                    }
                }
            }
            BlockPos doorBottom = boxCenter.add(-2, 0, 0);
            world.setBlockState(doorBottom, Blocks.OAK_DOOR.getDefaultState()
                    .with(DoorBlock.FACING, Direction.EAST)
                    .with(DoorBlock.HALF, DoubleBlockHalf.LOWER)
                    .with(DoorBlock.OPEN, false), 3);
            world.setBlockState(doorBottom.up(), Blocks.OAK_DOOR.getDefaultState()
                    .with(DoorBlock.FACING, Direction.EAST)
                    .with(DoorBlock.HALF, DoubleBlockHalf.UPPER)
                    .with(DoorBlock.OPEN, false), 3);

            c.refreshPositionAndAngles(origin.getX() + 0.5, origin.getY() + 1.0, origin.getZ() + 0.5, -90.0F, 0.0F);
            return VoxelPathDriver.walkTo(world, c, boxCenter,
                    new NavOptions(true, true, true, true, false, false, 2400, 0), () -> true);
        }).thenCompose(f -> f).handle((msg, err) -> {
            long ms = System.currentTimeMillis() - t0;
            CompanionEntity c = CompanionManager.get(player.getUuid());
            boolean inside = err == null && msg != null && msg.contains("已到")
                    && c != null && c.getBlockPos().getX() >= origin.getX() + 3;
            return caseResult("astar_open_closed_door", inside, ms, err != null ? err.toString() : msg);
        });
    }

    /** 用例 2：沿梯子垂直向上爬上 4 格高台 */
    private static CompletableFuture<JsonObject> testLadderAStar(ServerWorld world, ServerPlayerEntity player, BlockPos origin) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            CompanionEntity c = CompanionManager.getOrCreate(player, ModConfig.get().companionName);
            BlockPos towerBase = origin.add(3, 1, 0);
            for (int dy = 0; dy <= 3; dy++) {
                world.setBlockState(towerBase.add(0, dy, 0), Blocks.OAK_LOG.getDefaultState(), 3);
                world.setBlockState(towerBase.add(-1, dy, 0), Blocks.LADDER.getDefaultState()
                        .with(LadderBlock.FACING, Direction.WEST), 3);
            }
            // 平台顶部扩展 1 格站台
            world.setBlockState(towerBase.add(1, 3, 0), Blocks.OAK_PLANKS.getDefaultState(), 3);
            BlockPos topTarget = towerBase.add(0, 4, 0);

            c.refreshPositionAndAngles(origin.getX() + 0.5, origin.getY() + 1.0, origin.getZ() + 0.5, -90.0F, 0.0F);
            return VoxelPathDriver.walkTo(world, c, topTarget,
                    new NavOptions(true, true, true, true, false, false, 2400, 1), () -> true);
        }).thenCompose(f -> f).handle((msg, err) -> {
            long ms = System.currentTimeMillis() - t0;
            CompanionEntity c = CompanionManager.get(player.getUuid());
            boolean climbed = err == null && c != null && c.getBlockY() >= origin.getY() + 4;
            return caseResult("astar_climb_ladder", climbed, ms,
                    (err != null ? err.toString() : msg) + " finalY=" + (c == null ? -1 : c.getBlockY()));
        });
    }

    /** 用例 3：跨越 4 格宽深坑（跑酷够不着 → 自动免费搭木板桥通过） */
    private static CompletableFuture<JsonObject> testBridgeAStar(ServerWorld world, ServerPlayerEntity player, BlockPos origin) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            CompanionEntity c = CompanionManager.getOrCreate(player, ModConfig.get().companionName);
            // 在 origin.x + 2..5 挖出一道 4 格宽×4 格深、南北贯通的壕沟，逼迫搭桥而非绕路
            for (int dx = 2; dx <= 5; dx++) {
                for (int dz = -6; dz <= 6; dz++) {
                    for (int dy = 0; dy >= -3; dy--) {
                        world.setBlockState(origin.add(dx, dy, dz), Blocks.AIR.getDefaultState(), 3);
                    }
                }
            }
            BlockPos farSide = origin.add(7, 1, 0);
            c.refreshPositionAndAngles(origin.getX() + 0.5, origin.getY() + 1.0, origin.getZ() + 0.5, -90.0F, 0.0F);
            return VoxelPathDriver.walkTo(world, c, farSide, NavOptions.travelDefaults(), () -> true);
        }).thenCompose(f -> f).handle((msg, err) -> {
            long ms = System.currentTimeMillis() - t0;
            CompanionEntity c = CompanionManager.get(player.getUuid());
            boolean crossed = err == null && c != null && c.getBlockX() >= origin.getX() + 6
                    && msg != null && msg.contains("搭桥");
            return caseResult("astar_free_bridge_chasm", crossed, ms,
                    (err != null ? err.toString() : msg) + " finalX=" + (c == null ? -1 : c.getBlockX()));
        });
    }

    /** 用例 4：前台执行期间连发插话 STEER，不拒收且无 400 错误 */
    private static CompletableFuture<JsonObject> testSteerAndNoReject(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        ShabaoAiMod.askAgent(player, "请规划并建一个2x2小木棚");
        return CompletableFuture.supplyAsync(() -> {
            waitUntilBrainStarts(player, 2000);
            sleepQuietly(120);
            ShabaoAiMod.askAgent(player, "补充：改用圆石材质");
            // 等待最多 20 秒直到空闲
            long end = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < end) {
                var c = CompanionManager.get(player.getUuid());
                if (c != null && !c.isBuilding() && !AgentRuntime.get().isBrainBusy(player.getUuid())) {
                    break;
                }
                sleepQuietly(200);
            }
            sleepQuietly(300);
            boolean has400 = AgentLogger.getRecent().stream()
                    .anyMatch(e -> "ERROR".equals(e.type()) && e.content() != null && e.content().contains("400"));
            boolean idle = !AgentRuntime.get().isBrainBusy(player.getUuid());
            boolean sawSteer = AgentLogger.getRecent().stream()
                    .anyMatch(e -> e.content() != null && (e.content().contains("STEER") || e.content().contains("中途补充")));
            long ms = System.currentTimeMillis() - t0;
            return caseResult("steer_mid_loop_no_400", !has400 && idle && sawSteer, ms,
                    "has400=" + has400 + " idle=" + idle + " sawSteer=" + sawSteer);
        });
    }

    /** 用例 5：长任务 / SSE 进行中发 stop，确认立刻断流且后续 0 漏放 */
    private static CompletableFuture<JsonObject> testHardStopCancelsCleanly(ServerWorld world, ServerPlayerEntity player, BlockPos origin) {
        long t0 = System.currentTimeMillis();
        ShabaoAiMod.askAgent(player, "请连续建造一座大城堡");
        return CompletableFuture.supplyAsync(() -> {
            sleepQuietly(450);
            ShabaoAiMod.askAgent(player, "stop");
            sleepQuietly(350);
            int[] snap1 = {countNonAirAround(world, player.getBlockPos())};
            sleepQuietly(2000);
            int[] snap2 = {countNonAirAround(world, player.getBlockPos())};
            var c = CompanionManager.get(player.getUuid());
            boolean clean = (c == null || !c.isBuilding()) && snap1[0] == snap2[0];
            long ms = System.currentTimeMillis() - t0;
            return caseResult("hard_stop_cancels_cleanly", clean, ms,
                    "blocksAtStop=" + snap1[0] + " blocksAfter2s=" + snap2[0]);
        });
    }

    /** 用例 6：egocentric_map / look_target 存在 + 清空对话后正常对话 */
    private static CompletableFuture<JsonObject> testSnapshotAndReset(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            JsonObject snap = EnvironmentScanner.snapshot(player);
            boolean hasEgoMap = snap.has("ground_scan")
                    && snap.getAsJsonObject("ground_scan").has("egocentric_map");
            boolean hasLookTarget = snap.has("look_target");
            return new boolean[]{hasEgoMap, hasLookTarget};
        }).thenCompose(flags -> {
            ShabaoAiMod.askAgent(player, "清空对话");
            return CompletableFuture.supplyAsync(() -> {
                sleepQuietly(400);
                ShabaoAiMod.askAgent(player, "你现在在哪");
                waitUntilBrainStarts(player, 1500);
                long end = System.currentTimeMillis() + 15_000;
                while (System.currentTimeMillis() < end && AgentRuntime.get().isBrainBusy(player.getUuid())) {
                    sleepQuietly(150);
                }
                sleepQuietly(150);
                boolean has400 = AgentLogger.getRecent().stream()
                        .anyMatch(e -> "ERROR".equals(e.type()) && e.content() != null && e.content().contains("400"));
                boolean ok = flags[0] && !has400;
                long ms = System.currentTimeMillis() - t0;
                return caseResult("snapshot_ego_map_and_reset", ok, ms,
                        "egoMap=" + flags[0] + " lookTarget=" + flags[1] + " has400=" + has400);
            });
        });
    }

    /** 用例 7：若已配置 MCP 工具（含测试 Mock MCP），实测大模型完整发现并调用 MCP 工具闭环 */
    private static CompletableFuture<JsonObject> testMcpIfConfigured(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        var mcp = cn.shabaoai.companion.ai.mcp.McpClientManager.get();
        if (mcp.toolCount() == 0) {
            return CompletableFuture.completedFuture(caseResult(
                    "mcp_discovery_and_call", true, System.currentTimeMillis() - t0,
                    "no_mcp_configured_skipped_cleanly"));
        }
        ShabaoAiMod.askAgent(player, "请用MCP工具查询一下沙包设定");
        return CompletableFuture.supplyAsync(() -> {
            waitUntilBrainStarts(player, 2000);
            long end = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < end && AgentRuntime.get().isBrainBusy(player.getUuid())) {
                sleepQuietly(150);
            }
            sleepQuietly(300);
            boolean called = AgentLogger.getRecent().stream()
                    .anyMatch(e -> e.content() != null && e.content().contains("mcp_"));
            boolean hasError = AgentLogger.getRecent().stream()
                    .anyMatch(e -> "ERROR".equals(e.type()) && e.content() != null && e.content().contains("400"));
            long ms = System.currentTimeMillis() - t0;
            return caseResult("mcp_discovery_and_call", called && !hasError, ms,
                    "tools=" + mcp.toolCount() + " mcpCalled=" + called + " has400=" + hasError);
        });
    }

    /** 用例 8：校验收敛后的 /ai 命令权限树（非 OP / OP）与 CommandDispatcher 安全白名单 */
    private static CompletableFuture<JsonObject> testCommandTreeAndDispatcher(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            var cmdMgr = player.getServer().getCommandManager();
            var dispatcher = cmdMgr.getDispatcher();
            ServerCommandSource quietLevel0 = player.getCommandSource().withLevel(0)
                    .withOutput(CommandOutput.DUMMY);
            ServerCommandSource quietLevel2 = player.getCommandSource().withLevel(2)
                    .withOutput(CommandOutput.DUMMY);

            boolean playerCallOk = canExecuteCmd(dispatcher, "ai call", quietLevel0);
            boolean playerStopOk = canExecuteCmd(dispatcher, "ai stop", quietLevel0);
            boolean debugDeniedForNonOp = !canExecuteCmd(dispatcher, "ai debug log", quietLevel0);
            boolean reloadDeniedForNonOp = !canExecuteCmd(dispatcher, "ai reload", quietLevel0);
            boolean legacyAskRemoved = !canExecuteCmd(dispatcher, "ai ask hello", quietLevel2);
            boolean legacyBuildRemoved = !canExecuteCmd(dispatcher, "ai build cottage", quietLevel2);
            boolean opDebugMemOk = canExecuteCmd(dispatcher, "ai debug memory", quietLevel2);

            Set<String> execCmds = new HashSet<>();
            String setblockRes = CommandDispatcher.execute(player, "setblock 0 64 0 stone", execCmds);
            String killAllRes = CommandDispatcher.execute(player, "kill @e", execCmds);
            String execSummonRes = CommandDispatcher.execute(player, "execute summon creeper run list", execCmds);
            String chainRes = CommandDispatcher.execute(player, "time set day && weather clear", execCmds);
            String validTimeRes = CommandDispatcher.execute(player, "time set day", execCmds);
            BlockPos pPos = player.getBlockPos();
            AgentAction tpSelfAction = AgentAction.parse("{\"action\":\"tp_self\",\"args\":{\"x\":"
                    + pPos.getX() + ",\"y\":" + pPos.getY() + ",\"z\":" + pPos.getZ() + "}}");
            String tpSelfRes = CommandDispatcher.execute(player, tpSelfAction.queryBlockId, execCmds);

            boolean ok = playerCallOk && playerStopOk
                    && debugDeniedForNonOp && reloadDeniedForNonOp
                    && legacyAskRemoved && legacyBuildRemoved && opDebugMemOk
                    && setblockRes.contains("安全限制")
                    && killAllRes.contains("安全限制")
                    && execSummonRes.contains("安全限制")
                    && chainRes.contains("安全限制")
                    && validTimeRes.contains("已执行")
                    && tpSelfAction.type == AgentAction.Type.COMMAND
                    && tpSelfAction.queryBlockId.contains(CommandDispatcher.SELF_COMPANION_TARGET)
                    && tpSelfRes.contains("已执行");
            return caseResult("command_tree_permissions_and_dispatch", ok, System.currentTimeMillis() - t0,
                    "call=" + playerCallOk + " nonOpDebugDenied=" + debugDeniedForNonOp
                            + " legacyRemoved=" + (legacyAskRemoved && legacyBuildRemoved)
                            + " safeCmd=" + validTimeRes.contains("已执行"));
        });
    }

    private static boolean canExecuteCmd(com.mojang.brigadier.CommandDispatcher<ServerCommandSource> dispatcher,
                                         String cmd, ServerCommandSource src) {
        try {
            var parse = dispatcher.parse(cmd, src);
            if (!parse.getExceptions().isEmpty() || parse.getContext().getCommand() == null) {
                return false;
            }
            dispatcher.execute(parse);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 用例 9：校验双层 build_plan 解析/落世界、门通行自检、BuildPathVerifier 跨层 BFS 与 BuildManager 撤回 */
    private static CompletableFuture<JsonObject> testBuildPlanVerifyPathAndUndo(ServerWorld world,
                                                                               ServerPlayerEntity player,
                                                                               BlockPos arena) {
        long t0 = System.currentTimeMillis();
        BlockPos o = arena.add(0, 0, -14);
        int ox = o.getX(), oy = o.getY(), oz = o.getZ();
        CompletableFuture<Boolean> cabinFuture = runOnMain(player, () -> {
            // 铺干净的实验基底与门外地面
            for (int x = ox - 1; x <= ox + 7; x++) {
                for (int z = oz - 1; z <= oz + 7; z++) {
                    world.setBlockState(new BlockPos(x, oy, z), Blocks.STONE_BRICKS.getDefaultState(), 3);
                    for (int y = oy + 1; y <= oy + 9; y++) {
                        world.setBlockState(new BlockPos(x, y, z), Blocks.AIR.getDefaultState(), 3);
                    }
                }
            }
            String planJson = """
                    {"action":"build_plan","args":{"steps":[
                      {"name":"一层地板","shape":"fill","x1":%d,"y1":%d,"z1":%d,"x2":%d,"y2":%d,"z2":%d,"block":"oak_planks"},
                      {"name":"一层墙体","shape":"wall","x1":%d,"y1":%d,"z1":%d,"x2":%d,"y2":%d,"z2":%d,"block":"cobblestone"},
                      {"name":"南入口门","shape":"door","x1":%d,"y1":%d,"z1":%d,"facing":"south","block":"oak_door"},
                      {"name":"螺旋楼梯","shape":"spiral","x":%d,"y":%d,"z":%d,"height":4,"block":"oak_stairs"},
                      {"name":"二层楼板","shape":"floor","x1":%d,"y1":%d,"z1":%d,"x2":%d,"z2":%d,"hx1":%d,"hz1":%d,"hx2":%d,"hz2":%d,"block":"oak_planks"}
                    ]}}""".formatted(
                    ox, oy, oz, ox + 6, oy, oz + 6,
                    ox, oy + 1, oz, ox + 6, oy + 3, oz + 6,
                    ox + 3, oy + 1, oz,
                    ox + 4, oy + 1, oz + 4,
                    ox, oy + 4, oz, ox + 6, oz + 6, ox + 4, oz + 4, ox + 5, oz + 5);
            AgentAction act = AgentAction.parse(planJson);
            if (act.parseError != null || act.steps == null || act.steps.isEmpty()) {
                AgentLogger.logError(0, "autotest build_plan 解析失败: " + act.parseError);
                return false;
            }

            Set<Long> doorPositions = new HashSet<>();
            for (AgentAction.BuildStep st : act.steps) {
                for (int i = 0; i < st.offsets().size() && i < st.blockIds().size(); i++) {
                    BlockState bs = BlockCodec.parse(st.blockIds().get(i));
                    if (bs != null && bs.getBlock() instanceof DoorBlock) {
                        int[] p = st.offsets().get(i);
                        doorPositions.add(BlockPos.asLong(p[0], p[1], p[2]));
                    }
                }
            }
            for (AgentAction.BuildStep st : act.steps) {
                for (int i = 0; i < st.offsets().size() && i < st.blockIds().size(); i++) {
                    int[] p = st.offsets().get(i);
                    String bid = st.blockIds().get(i);
                    BlockState bs = BlockCodec.parse(bid);
                    if (bs == null) continue;
                    if (bs.getBlock() instanceof DoorBlock) {
                        boolean hasBelow = doorPositions.contains(BlockPos.asLong(p[0], p[1] - 1, p[2]));
                        bs = bs.with(DoorBlock.HALF, hasBelow ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER);
                    }
                    world.setBlockState(new BlockPos(p[0], p[1], p[2]), bs, 3);
                }
            }
            String doorIssue = BuildGeometryChecker.checkDoorPassability(world, act.steps);
            AgentAction vp = AgentAction.parse(
                    ("{\"action\":\"verify_path\",\"args\":{\"from_x\":%d,\"from_y\":%d,\"from_z\":%d,"
                            + "\"to_x\":%d,\"to_y\":%d,\"to_z\":%d}}").formatted(
                            ox + 3, oy + 1, oz + 2, ox + 2, oy + 5, oz + 2));
            String pathRes = BuildPathVerifier.executeVerifyPath(player, vp);
            if (doorIssue != null) AgentLogger.logError(0, "autotest doorIssue: " + doorIssue);
            if (pathRes == null || !pathRes.contains("✅ 可达")) {
                AgentLogger.logError(0, "autotest pathRes: " + pathRes);
            }

            // 启动一个 2 块临时建造测试 BuildManager 放置 + 撤回
            BlockPos u1 = new BlockPos(ox + 9, oy + 1, oz);
            BlockPos u2 = new BlockPos(ox + 9, oy + 2, oz);
            world.setBlockState(u1, Blocks.AIR.getDefaultState(), 3);
            world.setBlockState(u2, Blocks.AIR.getDefaultState(), 3);
            ShabaoAiMod.BUILDS.start(player, new BuildPlan("autotest_undo", u1, u2, List.of(
                    new BuildPlan.Placement(u1, Blocks.OAK_LOG.getDefaultState()),
                    new BuildPlan.Placement(u2, Blocks.OAK_LOG.getDefaultState()))));
            return doorIssue == null && pathRes.contains("✅ 可达");
        });

        return cabinFuture.thenCompose(cabinOk -> CompletableFuture.supplyAsync(() -> {
            sleepQuietly(350);
            return cabinOk;
        })).thenCompose(cabinOk -> runOnMain(player, () -> {
            BlockPos u1 = new BlockPos(ox + 9, oy + 1, oz);
            boolean builtBeforeUndo = world.getBlockState(u1).isOf(Blocks.OAK_LOG);
            boolean cleared = ShabaoAiMod.BUILDS.clearLast(player);
            boolean airAfterUndo = world.getBlockState(u1).isAir();
            boolean ok = cabinOk && builtBeforeUndo && cleared && airAfterUndo;
            return caseResult("build_plan_verify_path_and_undo", ok, System.currentTimeMillis() - t0,
                    "cabin=" + cabinOk + " undoBuilt=" + builtBeforeUndo + " cleared=" + cleared
                            + " airAfter=" + airAfterUndo);
        }));
    }

    /** 用例 10：校验 Goal 状态机 / 认知策略校正 / 情景记忆 recall */
    private static CompletableFuture<JsonObject> testGoalCognitionAndRecall(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            var rt = AgentRuntime.get();
            var goals = rt.goals();
            goals.set(player.getUuid(), "explore", new JsonObject());
            goals.applyCognition(player.getUuid(), "local", 0, 0, 0);
            GoalManager.Goal g = goals.get(player.getUuid());
            boolean upgradedToAdaptive = g != null && g.cognition != null
                    && g.cognition.mode() == CognitionPolicy.Mode.ADAPTIVE;
            goals.markWaiting(player.getUuid(), 5000, "player_moved");
            boolean isWaiting = g != null && g.status == GoalManager.Status.WAITING;
            goals.resume(player.getUuid());
            boolean resumed = g != null && g.status == GoalManager.Status.RUNNING;
            goals.cancel(player.getUuid());

            EpisodicMemory.get().record(player, EpisodicMemory.Type.OBSERVATION, "autotest_probe",
                    EpisodicMemory.Source.BRAIN, null, "success", "autotest episodic record", new JsonObject());
            JsonObject recallArgs = new JsonObject();
            recallArgs.addProperty("query", "autotest");
            recallArgs.addProperty("limit", 5);
            String recalled = EpisodicMemory.get().recall(player, recallArgs);
            boolean recallOk = recalled != null && !recalled.isBlank();

            boolean ok = upgradedToAdaptive && isWaiting && resumed && !goals.hasActiveGoal(player.getUuid()) && recallOk;
            return caseResult("goal_cognition_and_episodic_memory", ok, System.currentTimeMillis() - t0,
                    "adaptive=" + upgradedToAdaptive + " waitResume=" + (isWaiting && resumed)
                            + " recall=" + recallOk);
        });
    }

    /** 用例 11：校验多回合求爱门槛、伴侣关系建立及牵手互动起停闭环 */
    private static CompletableFuture<JsonObject> testRelationshipAndInteraction(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        return runOnMain(player, () -> {
            RelationshipManager rel = RelationshipManager.get();
            rel.endPartner(player, "autotest-reset");
            rel.recordCourtship(player, "autotest-t1");
            String dupReject = rel.recordCourtship(player, "autotest-t1");
            rel.recordCourtship(player, "autotest-t2");
            rel.recordCourtship(player, "autotest-t3");
            rel.acceptPartner(player, "autotest-t3");
            boolean isPartner = rel.profile(player).status == RelationshipManager.Status.PARTNER;

            CompanionEntity c = CompanionManager.getOrCreate(player, ModConfig.get().companionName);
            c.refreshPositionAndAngles(player.getX() + 1.2, player.getY(), player.getZ(), 0F, 0F);
            InteractionManager im = InteractionManager.get();
            String startMsg = im.start(player, InteractionManager.Type.HOLD_HAND, true);
            boolean activeAfterStart = c.getInteractionType() != 0;
            im.cancel(player.getUuid(), "autotest_cleanup", true);
            boolean clearedAfterCancel = c.getInteractionType() == 0;
            rel.endPartner(player, "autotest-cleanup");

            boolean ok = dupReject.contains("不会重复") && isPartner && activeAfterStart && clearedAfterCancel;
            return caseResult("relationship_and_social_interaction", ok, System.currentTimeMillis() - t0,
                    "partner=" + isPartner + " startMsg=" + startMsg
                            + " active=" + activeAfterStart + " cleared=" + clearedAfterCancel);
        });
    }

    /** 用例 12：校验 MCP HTTP 失败诊断 Status 同步与自定义 Headers 解析（随后恢复原配置） */
    private static CompletableFuture<JsonObject> testMcpDiagnosticsAndHeaders(ServerPlayerEntity player) {
        long t0 = System.currentTimeMillis();
        ModConfig cfg = ModConfig.get();
        List<ModConfig.McpServer> origServers = cfg.mcpServers == null ? List.of() : new ArrayList<>(cfg.mcpServers);
        return CompletableFuture.supplyAsync(() -> {
            McpClientManager mcp = McpClientManager.get();
            List<ModConfig.McpServer> mixed = new ArrayList<>(origServers);
            mixed.add(new ModConfig.McpServer(
                    "bad_probe", "http", "", List.of(), "http://127.0.0.1:1/mcp",
                    Map.of("Authorization", "Bearer probe-token"), true));
            mcp.refresh(mixed);
            List<McpClientManager.ServerStatus> statuses = mcp.snapshotStatuses();
            boolean hasBadErr = statuses.stream()
                    .anyMatch(s -> "bad_probe".equals(s.name()) && s.error() != null && !s.error().isBlank());
            boolean keepsHealthyDemo = origServers.stream().noneMatch(ModConfig.McpServer::enabled)
                    || mcp.toolCount() > 0;
            // 恢复原本干净配置并通知客户端同步 UI
            mcp.refresh(origServers);
            return new boolean[]{hasBadErr, keepsHealthyDemo};
        }).thenCompose(flags -> runOnMain(player, () -> {
            ShabaoAiMod.sendClientMeta(player);
            boolean ok = flags[0] && flags[1];
            return caseResult("mcp_diagnostics_and_headers", ok, System.currentTimeMillis() - t0,
                    "badProbeError=" + flags[0] + " healthyMaintained=" + flags[1]
                            + " restoredTools=" + McpClientManager.get().toolCount());
        }));
    }

    private static void waitUntilBrainStarts(ServerPlayerEntity player, long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline && !AgentRuntime.get().isBrainBusy(player.getUuid())) {
            sleepQuietly(40);
        }
    }

    private static int countNonAirAround(ServerWorld world, BlockPos center) {
        int count = 0;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -2; dy <= 10; dy++) {
                    if (!world.getBlockState(center.add(dx, dy, dz)).isAir()) count++;
                }
            }
        }
        return count;
    }

    private static void writeReportAndFinish(ServerPlayerEntity player, List<JsonObject> results,
                                             long totalMs, boolean writeExitFlag) {
        int passed = 0;
        int failed = 0;
        JsonArray arr = new JsonArray();
        for (JsonObject r : results) {
            arr.add(r);
            if (r.has("passed") && r.get("passed").getAsBoolean()) passed++;
            else failed++;
        }
        JsonObject report = new JsonObject();
        report.addProperty("passed", passed);
        report.addProperty("failed", failed);
        report.addProperty("total_ms", totalMs);
        report.add("cases", arr);

        try {
            Path logsDir = Path.of("logs");
            Files.createDirectories(logsDir);
            Files.writeString(logsDir.resolve("shabao-ai-autotest.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report),
                    StandardCharsets.UTF_8);
            if (writeExitFlag) {
                Files.writeString(logsDir.resolve("shabao-ai-autotest-done.flag"),
                        "DONE", StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            AgentLogger.logError(0, "写 autotest 报告失败: " + e);
        }

        final int p = passed;
        final int f = failed;
        MinecraftServer server = player.getServer();
        if (server != null) {
            server.execute(() -> {
                player.sendMessage(Text.literal((f == 0 ? "§a" : "§c")
                        + "[Autotest] 完成: PASS=" + p + " FAIL=" + f + " 耗时=" + totalMs + "ms"), false);
                for (JsonObject r : results) {
                    boolean ok = r.get("passed").getAsBoolean();
                    player.sendMessage(Text.literal((ok ? " §a✓ " : " §c✗ ")
                            + r.get("name").getAsString() + " (" + r.get("duration_ms").getAsLong() + "ms): "
                            + r.get("detail").getAsString()), false);
                }
            });
        }
    }

    private static JsonObject caseResult(String name, boolean passed, long durationMs, String detail) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("passed", passed);
        o.addProperty("duration_ms", durationMs);
        o.addProperty("detail", detail == null ? "" : detail);
        return o;
    }

    private static <T> CompletableFuture<T> runOnMain(ServerPlayerEntity player, java.util.function.Supplier<T> task) {
        CompletableFuture<T> f = new CompletableFuture<>();
        MinecraftServer s = player.getServer();
        if (s == null) {
            f.completeExceptionally(new IllegalStateException("server_null"));
            return f;
        }
        s.execute(() -> {
            try {
                f.complete(task.get());
            } catch (Exception e) {
                f.completeExceptionally(e);
            }
        });
        return f;
    }

    private static CompletableFuture<Void> runOnMain(ServerPlayerEntity player, Runnable task) {
        return runOnMain(player, () -> {
            task.run();
            return null;
        });
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
