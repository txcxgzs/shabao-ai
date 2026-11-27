/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/**
 * 轻量游戏内 HUD 浮层：
 * <ul>
 *   <li>AI 思考/生成期间在左上角显示紧凑状态胶囊，彻底告别旧版把原版聊天栏刷屏顶飞的弊病；</li>
 *   <li>出现确认请求时在快捷栏上方弹出带倒计时的 {@code [Y] 同意 / [N] 拒绝} 卡片。</li>
 * </ul>
 */
public final class CompanionHudOverlay {

    private CompanionHudOverlay() {}

    public static void render(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.options.hudHidden || client.currentScreen != null) return;
        if (client.player == null) return;

        int sw = client.getWindow().getScaledWidth();
        int sh = client.getWindow().getScaledHeight();

        // 1. 左上角 AI 实时思考/生成状态胶囊
        String phase = CompanionUiState.getLivePhase();
        if (phase != null && !phase.isBlank()) {
            String label = switch (phase) {
                case "thinking" -> "§d💭 沙包思考中 (" + CompanionUiState.getLiveTitle() + ")";
                case "streaming" -> "§a✎ 沙包组织回复 (" + CompanionUiState.getLiveTitle() + ")";
                default -> "§e● " + phase;
            };
            String hint = " §8| §7按 G 打开对话";
            String line = label + hint;
            int w = client.textRenderer.getWidth(line) + 12;
            drawBox(ctx, 8, 8, w, 18, 0xCC0F141E, 0xFF475569);
            ctx.drawTextWithShadow(client.textRenderer, line, 14, 13, 0xFFFFFF);
        }

        // 2. 底部快捷栏上方确认卡片（[Y] 同意 / [N] 拒绝）
        if (CompanionUiState.hasPendingConfirm()) {
            String prompt = CompanionUiState.getConfirmPrompt();
            if (prompt != null && prompt.length() > 46) prompt = prompt.substring(0, 46) + "…";
            String line1 = "§e⚠ " + CompanionUiState.getConfirmTitle() + "请求确认：§f" + (prompt == null ? "" : prompt);
            String line2 = "§a[Y] 同意执行   §c[N] 拒绝取消";
            int boxW = Math.max(220, Math.max(client.textRenderer.getWidth(line1), client.textRenderer.getWidth(line2)) + 20);
            int boxH = 38;
            int x = (sw - boxW) / 2;
            int y = sh - 96;
            drawBox(ctx, x, y, boxW, boxH, 0xDE1B150A, 0xFFE69F00);
            ctx.drawTextWithShadow(client.textRenderer, line1, x + 10, y + 6, 0xFFFFFF);
            ctx.drawTextWithShadow(client.textRenderer, line2, x + 10, y + 19, 0xFFFFFF);
            int progW = (int) ((boxW - 4) * CompanionUiState.getConfirmProgress());
            ctx.fill(x + 2, y + boxH - 4, x + 2 + progW, y + boxH - 2, 0xFFE69F00);
        }
    }

    private static void drawBox(DrawContext ctx, int x, int y, int w, int h, int bg, int border) {
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.fill(x, y, x + w, y + 1, border);
        ctx.fill(x, y + h - 1, x + w, y + h, border);
        ctx.fill(x, y, x + 1, y + h, border);
        ctx.fill(x + w - 1, y, x + w, y + h, border);
    }
}
