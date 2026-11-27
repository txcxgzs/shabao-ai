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
 * 统一动作回执格式化器（ToolReceipt）。
 *
 * <p>为所有工具提供精炼、按职责区分的结构化回执：
 * <ul>
 *   <li>建造类动作（place / build_plan）才汇报方块变化、累计进度与最新建筑记忆；</li>
 *   <li>只读/控制/社交动作汇报简洁的状态标头（ok / error）与实际事实，避免噪音刷屏；</li>
 *   <li>失败/拦截类结果附带明确原因，帮助模型决定“换目标/修正参数/停止”，而不是盲目重试。</li>
 * </ul>
 */
public final class ToolReceipt {

    private ToolReceipt() {}

    /**
     * 构造标准化工具结果正文。
     *
     * @param actionDesc    动作简洁描述
     * @param idx           当前回复中的动作序号（从 0 开始）
     * @param total         本轮总动作数
     * @param isBuildAction 是否属于建造/放方块类动作
     * @param blocksDelta   本次放置方块增量
     * @param blocksTotal   本轮会话累计放置方块数
     * @param memoryReceipt 一行建筑记忆摘要（仅建造类附加）
     * @param rawResult     工具本身返回的事实文本
     * @return 可直接写入 role="tool" 或 fallback system 的格式化内容
     */
    public static String format(String actionDesc,
                                int idx,
                                int total,
                                boolean isBuildAction,
                                int blocksDelta,
                                int blocksTotal,
                                String memoryReceipt,
                                String rawResult) {
        String body = rawResult == null ? "" : rawResult.trim();
        boolean isError = looksLikeError(body);

        StringBuilder sb = new StringBuilder();
        sb.append("[上一动作] ").append(actionDesc == null ? "unknown" : actionDesc);
        if (total > 1) {
            sb.append(" (第 ").append(idx + 1).append("/").append(total).append(" 个)");
        }
        sb.append(" | status=").append(isError ? "error" : "ok");

        if (isBuildAction) {
            sb.append("\n[本次放置] ").append(blocksDelta).append(" 方块")
                    .append(" [累计] ").append(blocksTotal).append(" 方块");
            if (memoryReceipt != null && !memoryReceipt.isBlank()) {
                sb.append(" [建筑记忆] ").append(memoryReceipt);
            }
        }
        if (isError) {
            sb.append("\n[下一步建议] 请先根据失败原因调整坐标、改用替代方案，或向玩家说明阻塞点，不要原样重复失败参数。");
        }
        if (!body.isEmpty()) {
            sb.append("\n\n").append(body);
        }
        return sb.toString();
    }

    private static boolean looksLikeError(String body) {
        if (body == null || body.isEmpty()) return false;
        String head = body.length() > 80 ? body.substring(0, 80) : body;
        return head.startsWith("错误")
                || head.startsWith("失败")
                || head.startsWith("拦截")
                || head.startsWith("拒绝")
                || head.startsWith("无法")
                || head.startsWith("未知")
                || head.contains("\"ok\":false")
                || head.contains("不可达")
                || head.contains("不能");
    }
}
