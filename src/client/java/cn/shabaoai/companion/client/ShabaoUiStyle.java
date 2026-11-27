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
 * 沙包 AI 客户端视觉令牌与无边框平涂原语。
 *
 * <p>对齐 Telegram Desktop（Night / Day Blue）色板与像素微图标语言：
 * 去边框网格、以底色层级和像素图标代替线框文字块。
 */
final class ShabaoUiStyle {

    private ShabaoUiStyle() {}

    static final Identifier STEVE_TEX = Identifier.of("minecraft", "textures/entity/player/wide/steve.png");

    // ---- 语义色板 ----
    record Theme(
            boolean dark,
            int scrim,
            int ground, int dot,
            int band, int divider, int outerBorder,
            int text, int textDim, int faint,
            int aiFill, int ownFill, int inMeta, int outMeta,
            int active, int onActive,
            int hoverWash,
            int serviceBg, int serviceFg,
            int cta, int accent,
            int thoughtWash, int thoughtBar,
            int ok, int warn, int danger) {}

    static final Theme NIGHT = new Theme(
            true,
            0x78060A10,
            0xFF0E1621, 0x0BFFFFFF,
            0xFF17212B, 0xFF0B1118, 0xFF0B1118,
            0xFFF5F5F5, 0xFF7B8E9F, 0xFF536677,
            0xFF182533, 0xFF2B5278, 0xFF6D7F8F, 0xFF8AB4DF,
            0xFF2B5278, 0xFFFFFFFF,
            0x18FFFFFF,
            0xD0213040, 0xFFFFFFFF,
            0xFF5288C1, 0xFF6AB3F3,
            0x14FFFFFF, 0xFF9C88FF,
            0xFF57AB5A, 0xFFD9A23C, 0xFFEC5353);

    static final Theme DAY = new Theme(
            false,
            0x55001020,
            0xFFD7E3EC, 0x162B5278,
            0xFFFFFFFF, 0xFFE3E8EE, 0xFFB8C4CE,
            0xFF1A1D24, 0xFF7B8894, 0xFF9BA6B0,
            0xFFFFFFFF, 0xFFDEF1FD, 0xFF8D9AA6, 0xFF5E8FB6,
            0xFF419FD9, 0xFFFFFFFF,
            0x0F000000,
            0x66005180, 0xFFFFFFFF,
            0xFF40A7E3, 0xFF168ACD,
            0x10000000, 0xFF6C5CE7,
            0xFF3E9C45, 0xFFC58A1E, 0xFFD64545);

    static volatile boolean darkMode = true;

    static Theme theme() {
        return darkMode ? NIGHT : DAY;
    }

    // ---- 基础几何尺寸 ----
    static final int HEADER_H = 28;
    static final int LINE_H = 10;
    static final int AV_SIZE = 18;
    static final int AV_GAP = 5;
    static final int PAD_H = 7;
    static final int PAD_V = 4;
    static final int BLOCK_GAP = 7;
    static final int RUN_GAP = 2;
    static final int TRACE_BAR_W = 2;

    /** 1px 细描边盒子（仅用于最外层浮窗轮廓或确认条）。 */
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

    /** 绘制聊天区壁纸微点阵（Telegram Desktop 标志性细腻质感）。 */
    static void drawWallpaper(DrawContext ctx, int x, int y, int w, int h, Theme th) {
        ctx.fill(x, y, x + w, y + h, th.ground());
        int step = 12;
        int startX = ((x + 5) / step) * step;
        int startY = ((y + 5) / step) * step;
        for (int py = startY; py < y + h; py += step) {
            int offset = ((py / step) & 1) == 0 ? 0 : step / 2;
            for (int px = startX + offset; px < x + w; px += step) {
                if (px >= x && px < x + w && py >= y && py < y + h) {
                    ctx.fill(px, py, px + 1, py + 1, th.dot());
                }
            }
        }
    }

    /** 绘制无边框平滑像素小尾巴气泡（左下或右下指向头像）。 */
    static void drawBubbleTail(DrawContext ctx, int edgeX, int bottomY, boolean rightSide, int fill) {
        int[] widths = {4, 2, 1};
        for (int i = 0; i < widths.length; i++) {
            int rowY = bottomY - 1 - i;
            int len = widths[i];
            if (!rightSide) {
                ctx.fill(edgeX - len, rowY, edgeX, rowY + 1, fill);
            } else {
                ctx.fill(edgeX, rowY, edgeX + len, rowY + 1, fill);
            }
        }
    }

    /** 绘制无粗边框的干净角色头像（人脸 + Hat 图层）。 */
    static void drawSkinHead(DrawContext ctx, Identifier skinTex, int x, int y, int size) {
        Identifier tex = skinTex != null ? skinTex : STEVE_TEX;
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

    // ---- 9×9 纯像素矢量微图标（无锯齿、零贴图依赖） ----
    enum Icon {
        SEND(new String[]{
                "         ",
                "##       ",
                "####     ",
                "######   ",
                "######## ",
                "######   ",
                "####     ",
                "##       ",
                "         "
        }),
        STOP(new String[]{
                "         ",
                " ####### ",
                " ####### ",
                " ####### ",
                " ####### ",
                " ####### ",
                " ####### ",
                " ####### ",
                "         "
        }),
        THOUGHT(new String[]{
                "   ###   ",
                "  #   #  ",
                " #     # ",
                " #  #  # ",
                "  # # #  ",
                "   ###   ",
                "   ###   ",
                "    #    ",
                "         "
        }),
        TRASH(new String[]{
                "   ###   ",
                " ####### ",
                "         ",
                "  # # #  ",
                "  # # #  ",
                "  # # #  ",
                "  # # #  ",
                "  #####  ",
                "         "
        }),
        CLOSE(new String[]{
                "         ",
                " #     # ",
                "  #   #  ",
                "   # #   ",
                "    #    ",
                "   # #   ",
                "  #   #  ",
                " #     # ",
                "         "
        }),
        MOON(new String[]{
                "   ###   ",
                "  ##     ",
                " ##      ",
                " ##      ",
                " ##      ",
                "  ##   # ",
                "   ##### ",
                "    ###  ",
                "         "
        }),
        SUN(new String[]{
                "    #    ",
                " # ### # ",
                "  #####  ",
                " ####### ",
                "  #####  ",
                " # ### # ",
                "    #    ",
                "         ",
                "         "
        }),
        EXPAND(new String[]{
                "    #### ",
                "      ## ",
                "     # # ",
                "    #  # ",
                " ###     ",
                " #       ",
                " #       ",
                " #####   ",
                "         "
        });

        final String[] rows;

        Icon(String[] rows) {
            this.rows = rows;
        }
    }

    static void drawIcon(DrawContext ctx, Icon icon, int x, int y, int color) {
        for (int r = 0; r < icon.rows.length; r++) {
            String row = icon.rows[r];
            for (int c = 0; c < row.length(); c++) {
                if (row.charAt(c) == '#') {
                    ctx.fill(x + c, y + r, x + c + 1, y + r + 1, color);
                }
            }
        }
    }

    /** 幽灵图标按钮：默认无底无框，仅悬停微亮；支持 tooltip 回调。 */
    static Rect drawGhostIcon(DrawContext ctx, int x, int y, int size,
                              Icon icon, int normalColor, int hoverColor,
                              Theme th, int mx, int my) {
        boolean hovered = mx >= x && mx < x + size && my >= y && my < y + size;
        if (hovered) {
            ctx.fill(x, y, x + size, y + size, th.hoverWash());
        }
        int ix = x + (size - 9) / 2;
        int iy = y + (size - 9) / 2;
        drawIcon(ctx, icon, ix, iy, hovered ? hoverColor : normalColor);
        return new Rect(x, y, size, size);
    }

    /** 柔和无硬边框药丸按钮（仅用于危险确认卡 [Y 同意 / N 拒绝] 等明确操作）。 */
    static Rect drawSoftPill(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                             String label, int mx, int my,
                             int fill, int hoverFill, int textColor) {
        boolean hovered = mx >= x && mx < x + w && my >= y && my < y + h;
        ctx.fill(x, y, x + w, y + h, hovered ? hoverFill : fill);
        int tw = tr.getWidth(label);
        ctx.drawText(tr, label, x + (w - tw) / 2, y + (h - tr.fontHeight) / 2 + 1, textColor, false);
        return new Rect(x, y, w, h);
    }

    static int phaseColor(Theme th, String phase) {
        if (phase == null || phase.isBlank() || "idle".equals(phase)) return th.ok();
        if ("thinking".equals(phase)) return th.thoughtBar();
        if ("streaming".equals(phase)) return th.accent();
        if ("confirm".equals(phase)) return th.warn();
        return th.accent();
    }

    static String phaseLabel(String phase, String title, long durationMs) {
        if (phase == null || phase.isBlank() || "idle".equals(phase)) return "在线";
        if ("thinking".equals(phase)) {
            return durationMs > 0 ? String.format("思考中 %.1fs", durationMs / 1000.0) : "正在思考…";
        }
        if ("streaming".equals(phase)) return "正在输入…";
        if ("confirm".equals(phase)) return "等待确认";
        if (title != null && !title.isBlank()) return title;
        return "执行中";
    }

    record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    record ActionZone(Rect rect, Runnable action, String tooltip) {
        ActionZone(Rect rect, Runnable action) {
            this(rect, action, null);
        }
    }
}
