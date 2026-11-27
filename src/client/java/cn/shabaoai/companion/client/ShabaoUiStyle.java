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
import net.minecraft.util.Identifier;

/**
 * 沙包 AI 客户端统一设计令牌与方角平涂原语。
 *
 * <p>对齐现代 Telegram Desktop 信息密度与 Minecraft 深色玻璃平涂美学：
 * <ul>
 *   <li>高不透明度深岩灰底板，杜绝背后原版聊天透字；</li>
 *   <li>全部 1px 方角描边 + 横向细分割线，不使用臃肿的原版立体石质按钮；</li>
 *   <li>思考/工具过程使用左竖条引用块（2px 强调条 + 极淡底），与气泡正文一眼区分。</li>
 * </ul>
 */
final class ShabaoUiStyle {

    private ShabaoUiStyle() {}

    // ---- 语义色板（暗色主题） ----
    static final int SCRIM_BG = 0x9E07090E;
    static final int PANEL_BG = 0xF7161820;
    static final int SIDEBAR_BG = 0xFF1B1D26;
    static final int HEADER_BG = 0xFF20222C;
    static final int INPUT_BAR_BG = 0xFF212430;
    static final int DIVIDER = 0xFF313442;
    static final int BORDER_OUTER = 0xFF3A3E4E;
    static final int BORDER_SUBTLE = 0xFF2E3240;

    static final int TEXT_PRIMARY = 0xFFF0F2F7;
    static final int TEXT_SECONDARY = 0xFFA9AFBE;
    static final int TEXT_MUTED = 0xFF707789;

    static final int ACCENT = 0xFF5B9CFF;
    static final int ACCENT_SOFT = 0xFF223452;
    static final int HOVER_ROW = 0xFF272B38;
    static final int SELECTED_ROW = 0xFF26354D;

    static final int USER_BUBBLE_BG = 0xFF1E374D;
    static final int USER_BUBBLE_BORDER = 0xFF2E5475;
    static final int AI_BUBBLE_BG = 0xFF222530;
    static final int AI_BUBBLE_BORDER = 0xFF343848;

    static final int THOUGHT_BG = 0xFF1A1D29;
    static final int THOUGHT_BAR = 0xFF8E7CFF;

    static final int SERVICE_PILL_BG = 0xD8242834;
    static final int SERVICE_PILL_BORDER = 0xFF353A4A;

    static final int SUCCESS = 0xFF4CBB5A;
    static final int SUCCESS_SOFT = 0xFF1D3624;
    static final int WARNING = 0xFFD9A23C;
    static final int WARNING_SOFT = 0xFF362C18;
    static final int DANGER = 0xFFE5534B;
    static final int DANGER_SOFT = 0xFF3A2022;

    static final Identifier STEVE_TEX = Identifier.of("minecraft", "textures/entity/player/wide/steve.png");

    // ---- 基础几何尺寸 ----
    static final int HEADER_H = 30;
    static final int LINE_H = 10;
    static final int AV_SIZE = 18;
    static final int AV_GAP = 5;
    static final int PAD_H = 6;
    static final int PAD_V = 4;
    static final int BLOCK_GAP = 7;
    static final int RUN_GAP = 3;
    static final int TRACE_BAR_W = 2;

    /** 绘制标准 1px 方角矩形盒：外框 1px border + 内部 fill。 */
    static void box(DrawContext ctx, int x, int y, int w, int h, int fill, int border) {
        if (w <= 0 || h <= 0) return;
        ctx.fill(x, y, x + w, y + h, border);
        if (w > 2 && h > 2) {
            ctx.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        }
    }

    static void hline(DrawContext ctx, int x, int y, int w, int color) {
        if (w > 0) ctx.fill(x, y, x + w, y + 1, color);
    }

    static void vline(DrawContext ctx, int x, int y, int h, int color) {
        if (h > 0) ctx.fill(x, y, x + 1, y + h, color);
    }

    /** 绘制像素阶梯气泡小尾巴（左下或右下指向头像）。 */
    static void drawBubbleTail(DrawContext ctx, int bubbleEdgeX, int bubbleBottomY,
                               boolean rightSide, int fill, int border) {
        int[] widths = {4, 2, 1};
        if (!rightSide) {
            ctx.fill(bubbleEdgeX - 4, bubbleBottomY - 1, bubbleEdgeX + 1, bubbleBottomY, border);
        } else {
            ctx.fill(bubbleEdgeX - 1, bubbleBottomY - 1, bubbleEdgeX + 4, bubbleBottomY, border);
        }
        for (int i = 0; i < widths.length; i++) {
            int rowY = bubbleBottomY - 2 - i;
            int len = widths[i];
            if (!rightSide) {
                ctx.fill(bubbleEdgeX - len, rowY, bubbleEdgeX + 1, rowY + 1, border);
                if (len > 1) {
                    ctx.fill(bubbleEdgeX - len + 1, rowY, bubbleEdgeX + 1, rowY + 1, fill);
                }
            } else {
                ctx.fill(bubbleEdgeX - 1, rowY, bubbleEdgeX + len, rowY + 1, border);
                if (len > 1) {
                    ctx.fill(bubbleEdgeX - 1, rowY, bubbleEdgeX + len - 1, rowY + 1, fill);
                }
            }
        }
    }

    /** 绘制 MC 角色头像（含头饰 Hat 图层），附带 1px 细边框。 */
    static void drawSkinHead(DrawContext ctx, Identifier skinTex, int x, int y, int size, int borderColor) {
        Identifier tex = skinTex != null ? skinTex : STEVE_TEX;
        box(ctx, x - 1, y - 1, size + 2, size + 2, 0xFF101218, borderColor);
        // 64x64 皮肤脸部 UV=(8,8,8,8)，Hat UV=(40,8,8,8)
        ctx.drawTexture(tex, x, y, size, size, 8.0F, 8.0F, 8, 8, 64, 64);
        ctx.drawTexture(tex, x, y, size, size, 40.0F, 8.0F, 8, 8, 64, 64);
    }

    static Identifier companionSkin() {
        return CompanionSkinTexture.getOrFallback(STEVE_TEX);
    }

    static Identifier playerSkin(MinecraftClient client) {
        if (client != null && client.player != null) {
            return client.player.getSkinTextures().texture();
        }
        return STEVE_TEX;
    }

    /** 绘制扁平可点击按钮，并返回其矩形区域便于后续命中判定。 */
    static Rect drawFlatButton(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                               String label, int mx, int my,
                               int normalBg, int hoverBg,
                               int normalBorder, int hoverBorder,
                               int textColor) {
        boolean hovered = mx >= x && mx < x + w && my >= y && my < y + h;
        int bg = hovered ? hoverBg : normalBg;
        int bd = hovered ? hoverBorder : normalBorder;
        if (bd != 0) {
            box(ctx, x, y, w, h, bg, bd);
        } else if (bg != 0) {
            ctx.fill(x, y, x + w, y + h, bg);
        }
        int tw = tr.getWidth(label);
        int tx = x + Math.max(2, (w - tw) / 2);
        int ty = y + Math.max(1, (h - tr.fontHeight) / 2);
        ctx.drawText(tr, label, tx, ty, textColor, false);
        return new Rect(x, y, w, h);
    }

    /** 将阶段枚举映射为用户友好的状态颜色与简短文案。 */
    static int phaseColor(String phase) {
        if (phase == null || phase.isBlank() || "idle".equals(phase)) return SUCCESS;
        if ("thinking".equals(phase)) return THOUGHT_BAR;
        if ("streaming".equals(phase)) return ACCENT;
        if ("confirm".equals(phase)) return WARNING;
        return ACCENT;
    }

    static String phaseLabel(String phase, String title, long durationMs) {
        if (phase == null || phase.isBlank() || "idle".equals(phase)) return "● 在线待命";
        if ("thinking".equals(phase)) {
            return durationMs > 0 ? String.format("● 思考中 %.1fs", durationMs / 1000.0) : "● 思考中…";
        }
        if ("streaming".equals(phase)) return "● 正在回复…";
        if ("confirm".equals(phase)) return "● 等待确认";
        if (title != null && !title.isBlank()) return "● " + title;
        return "● 执行中";
    }

    /** 简单命中矩形，含点击动作回调。 */
    record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    record ActionZone(Rect rect, Runnable action) {}
}
