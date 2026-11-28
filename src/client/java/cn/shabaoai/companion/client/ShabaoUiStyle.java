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

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

/**
 * 沙包 AI 客户端视觉令牌与无边框平涂原语。
 *
 * <p>采用 Telegram Desktop Day Blue（默认）与 Night 双色板，搭配 MIT 授权的
 * {@code pixelarticons} 12×12 纯白像素精灵着色绘制，去线框、高对比、轻量流畅。
 */
final class ShabaoUiStyle {

    private ShabaoUiStyle() {}

    static final Identifier STEVE_TEX = Identifier.of("minecraft", "textures/entity/player/wide/steve.png");

    // ---- 12×12 pixelarticons 精灵纹理 ----
    static final Identifier ICON_SEND = sprite("icon_send");
    static final Identifier ICON_STOP = sprite("icon_stop");
    static final Identifier ICON_DELETE = sprite("icon_delete");
    static final Identifier ICON_MOON = sprite("icon_moon");
    static final Identifier ICON_SUN = sprite("icon_sun");
    static final Identifier ICON_PLUG = sprite("icon_plug");
    static final Identifier ICON_CPU = sprite("icon_cpu");
    static final Identifier ICON_CANCEL = sprite("icon_cancel");
    static final Identifier ICON_CHECK = sprite("icon_check");
    static final Identifier ICON_MESSAGE = sprite("icon_message");
    static final Identifier ICON_ROBOT = sprite("icon_robot");
    static final Identifier ICON_MORE = sprite("icon_more");
    static final Identifier ICON_SETTINGS = sprite("icon_settings");
    static final Identifier ICON_BACK = sprite("icon_back");
    static final Identifier ICON_COPY = sprite("icon_copy");
    static final Identifier ICON_CHEVRON_DOWN = sprite("chevron_down");

    private static Identifier sprite(String name) {
        return Identifier.of("shabao_ai", "textures/gui/sprites/" + name + ".png");
    }

    // ---- 语义色板（Telegram Day Blue & Night） ----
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

    static final Theme DAY = new Theme(
            false,
            0x660B1A2A,
            0xFFD7E3EC, 0x142B5278,
            0xFFFFFFFF, 0xFFE3E8EE, 0xFFAEBBC6,
            0xFF1A1D24, 0xFF7B8793, 0xFF9AA5AF,
            0xFFFFFFFF, 0xFFDEF1FD, 0xFF96A3B0, 0xFF6B97BC,
            0xFF419FD9, 0xFFFFFFFF,
            0x0E000000,
            0x66005180, 0xFFFFFFFF,
            0xFF40A7E3, 0xFF168ACD,
            0x12000000, 0xFF6C5CE7,
            0xFF3E9C45, 0xFFD08C1E, 0xFFD64545);

    static final Theme NIGHT = new Theme(
            true,
            0x78060A10,
            0xFF0E1621, 0x0BFFFFFF,
            0xFF17212B, 0xFF0E151E, 0xFF0B1118,
            0xFFF5F5F5, 0xFF708499, 0xFF4F6274,
            0xFF182533, 0xFF2B5278, 0xFF6D7F8F, 0xFF7DA8D3,
            0xFF2B5278, 0xFFFFFFFF,
            0x16FFFFFF,
            0xD5213040, 0xFFFFFFFF,
            0xFF5288C1, 0xFF6AB3F3,
            0x14FFFFFF, 0xFF9C88FF,
            0xFF57AB5A, 0xFFC79432, 0xFFEC3942);

    /** 默认使用清透高对比度的 Telegram Day Blue（与竞品默认主题一致），顶栏可一键切换 Night。 */
    static volatile boolean darkMode = false;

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

    /** 绘制聊天区壁纸微点阵。 */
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

    /** 绘制无边框平滑像素小尾巴气泡。 */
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

    /** 绘制无边框干净角色头像（人脸 + Hat 图层）。 */
    static void drawSkinHead(DrawContext ctx, Identifier skinTex, int x, int y, int size) {
        Identifier tex = skinTex != null ? skinTex : STEVE_TEX;
        RenderSystem.enableBlend();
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

    /** 按 ARGB 着色绘制 12×12 pixelarticons PNG 精灵。 */
    static void drawSprite(DrawContext ctx, Identifier spriteTex, int x, int y, int size, int argb) {
        RenderSystem.enableBlend();
        ctx.setShaderColor(
                ((argb >> 16) & 0xFF) / 255.0F,
                ((argb >> 8) & 0xFF) / 255.0F,
                (argb & 0xFF) / 255.0F,
                ((argb >>> 24) & 0xFF) / 255.0F);
        ctx.drawTexture(spriteTex, x, y, 0.0F, 0.0F, size, size, size, size);
        ctx.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    /** 幽灵关闭按钮（清晰对角线 × 像素叉号，避免误解为禁用标志）。 */
    static Rect drawGhostClose(DrawContext ctx, int x, int y, int boxSize,
                               int normalColor, int hoverColor,
                               Theme th, int mx, int my) {
        boolean hovered = mx >= x && mx < x + boxSize && my >= y && my < y + boxSize;
        if (hovered) {
            ctx.fill(x, y, x + boxSize, y + boxSize, th.hoverWash());
        }
        int col = hovered ? hoverColor : normalColor;
        int ix = x + (boxSize - 7) / 2;
        int iy = y + (boxSize - 7) / 2;
        for (int i = 0; i < 7; i++) {
            ctx.fill(ix + i, iy + i, ix + i + 1, iy + i + 1, col);
            ctx.fill(ix + 6 - i, iy + i, ix + 7 - i, iy + i + 1, col);
        }
        return new Rect(x, y, boxSize, boxSize);
    }

    /** 幽灵图标按钮：默认无底无框，仅悬停微亮；使用 12×12 PNG 像素图标。 */
    static Rect drawGhostSprite(DrawContext ctx, int x, int y, int boxSize,
                                Identifier spriteTex, int normalColor, int hoverColor,
                                Theme th, int mx, int my) {
        boolean hovered = mx >= x && mx < x + boxSize && my >= y && my < y + boxSize;
        if (hovered) {
            ctx.fill(x, y, x + boxSize, y + boxSize, th.hoverWash());
        }
        int iconSize = 12;
        int ix = x + (boxSize - iconSize) / 2;
        int iy = y + (boxSize - iconSize) / 2;
        drawSprite(ctx, spriteTex, ix, iy, iconSize, hovered ? hoverColor : normalColor);
        return new Rect(x, y, boxSize, boxSize);
    }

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
        if ("tool".equals(phase)) return th.warn();
        if ("streaming".equals(phase)) return th.accent();
        if ("confirm".equals(phase)) return th.warn();
        return th.accent();
    }

    static String phaseLabel(String phase, String title, long durationMs) {
        if (phase == null || phase.isBlank() || "idle".equals(phase)) return "在线";
        if ("thinking".equals(phase)) {
            return durationMs > 0 ? String.format("思考中 %.1fs", durationMs / 1000.0) : "正在思考…";
        }
        if ("tool".equals(phase)) {
            return (title != null && !title.isBlank()) ? ("调用 · " + title) : "执行工具中…";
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
