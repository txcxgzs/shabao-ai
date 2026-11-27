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

package cn.shabaoai.companion.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/**
 * 屏幕 HUD 悬浮胶囊：
 * 1) 左上角精简陪伴状态胶囊（带同伴头像 + 2px 强调条，打开对话窗时自动隐去）；
 * 2) 底部快捷栏上方的高对比度危险动作确认卡（按 Y 同意 / N 拒绝）。
 */
public final class CompanionHudOverlay {

    private CompanionHudOverlay() {}

    public static void render(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.options.hudHidden) return;
        if (mc.currentScreen instanceof CompanionChatScreen) return;

        TextRenderer tr = mc.textRenderer;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();

        // 1. 左上角状态胶囊（仅在 AI 思考/回复/执行工具时弹出）
        String phase = CompanionUiState.getLivePhase();
        if (phase != null && !phase.isBlank() && !"idle".equals(phase)) {
            String label = ShabaoUiStyle.phaseLabel(
                    phase, CompanionUiState.getLiveTitle(), CompanionUiState.getLiveDurationMs());
            String preview = CompanionUiState.getLivePreview();
            boolean hasSub = preview != null && !preview.isBlank();

            int textW = tr.getWidth(label);
            if (hasSub) {
                preview = trimPreview(tr, preview, 160);
                textW = Math.max(textW, tr.getWidth(preview));
            }
            int boxW = Math.min(210, Math.max(96, 28 + textW));
            int boxH = hasSub ? 30 : 20;
            int bx = 8;
            int by = 8;
            int accent = ShabaoUiStyle.phaseColor(phase);

            ShabaoUiStyle.box(ctx, bx, by, boxW, boxH, ShabaoUiStyle.PANEL_BG, ShabaoUiStyle.BORDER_OUTER);
            ctx.fill(bx + 1, by + 1, bx + 3, by + boxH - 1, accent);
            ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), bx + 6, by + (boxH - 12) / 2, 12, ShabaoUiStyle.BORDER_SUBTLE);

            ctx.drawText(tr, label, bx + 22, by + (hasSub ? 5 : 6), accent, false);
            if (hasSub) {
                ctx.drawText(tr, preview, bx + 22, by + 17, ShabaoUiStyle.TEXT_SECONDARY, false);
            }
        }

        // 2. 危险操作 [Y/N] 确认卡片（快捷栏正上方居中）
        if (CompanionUiState.hasPendingConfirm()) {
            String title = CompanionUiState.getConfirmTitle();
            String prompt = trimPreview(tr, CompanionUiState.getConfirmPrompt(), 220);
            int cardW = Math.max(210, Math.min(280, Math.max(tr.getWidth(title), tr.getWidth(prompt)) + 24));
            int cardH = 44;
            int cx = (sw - cardW) / 2;
            int cy = sh - 68 - cardH;

            ShabaoUiStyle.box(ctx, cx, cy, cardW, cardH, ShabaoUiStyle.PANEL_BG, ShabaoUiStyle.WARNING);
            ctx.fill(cx + 1, cy + 1, cx + 3, cy + cardH - 1, ShabaoUiStyle.WARNING);

            ctx.drawText(tr, "⚠ " + title, cx + 7, cy + 5, ShabaoUiStyle.WARNING, false);
            ctx.drawText(tr, prompt, cx + 7, cy + 16, ShabaoUiStyle.TEXT_PRIMARY, false);

            // 按键提示徽章
            int ky = cy + 28;
            ShabaoUiStyle.drawFlatButton(ctx, tr, cx + 7, ky, 44, 12, "Y 同意", -1, -1,
                    ShabaoUiStyle.SUCCESS_SOFT, ShabaoUiStyle.SUCCESS_SOFT,
                    ShabaoUiStyle.SUCCESS, ShabaoUiStyle.SUCCESS, 0xFFA6F2B0);
            ShabaoUiStyle.drawFlatButton(ctx, tr, cx + 56, ky, 44, 12, "N 拒绝", -1, -1,
                    ShabaoUiStyle.DANGER_SOFT, ShabaoUiStyle.DANGER_SOFT,
                    ShabaoUiStyle.DANGER, ShabaoUiStyle.DANGER, 0xFFFFB2AD);

            float prog = CompanionUiState.getConfirmProgress();
            int barW = Math.max(0, Math.round((cardW - 2) * prog));
            if (barW > 0) {
                ctx.fill(cx + 1, cy + cardH - 2, cx + 1 + barW, cy + cardH - 1, ShabaoUiStyle.WARNING);
            }
        }
    }

    private static String trimPreview(TextRenderer tr, String s, int maxW) {
        if (s == null) return "";
        String clean = s.replace('\n', ' ').trim();
        if (tr.getWidth(clean) <= maxW) return clean;
        return tr.trimToWidth(clean, Math.max(10, maxW - tr.getWidth("…"))) + "…";
    }
}
