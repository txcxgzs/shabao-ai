/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 专属 AI 伙伴对话面板（默认 G 键打开 / Esc 收起）。
 *
 * <p>采用 Minecraft 原版扁平方角深色半透明 + 1px 细描边视觉语言：
 * 气泡区分双方消息、支持思考内容折叠开关、内置“急停 STOP / 清空对话”按钮与内联确认条。
 */
public final class CompanionChatScreen extends Screen {

    private static final int BG_OVERLAY = 0x55000000;
    private static final int PANEL_BG = 0xE60F131B;
    private static final int HEADER_BG = 0xFF171E2A;
    private static final int BORDER_OUTER = 0xFF3A475C;
    private static final int BUBBLE_USER_BG = 0xFF16323F;
    private static final int BUBBLE_USER_BORDER = 0xFF2B6B82;
    private static final int BUBBLE_AI_BG = 0xFF1A2130;
    private static final int BUBBLE_AI_BORDER = 0xFF42516B;

    private TextFieldWidget input;
    private int scrollPx = Integer.MAX_VALUE;
    private int lastTotalHeight = 0;
    private int lastBodyHeight = 200;

    private ButtonWidget toggleThinkBtn;
    private ButtonWidget confirmYesBtn;
    private ButtonWidget confirmNoBtn;

    public CompanionChatScreen() {
        super(Text.literal("AI 伙伴对话"));
    }

    @Override
    protected void init() {
        int panelW = Math.min(460, this.width - 36);
        int panelH = Math.min(340, this.height - 28);
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        // 顶部工具按钮（靠右排布）
        this.addDrawableChild(ButtonWidget.builder(Text.literal("急停"), b -> CompanionUiState.sendUserMessage("stop"))
                .dimensions(left + panelW - 50, top + 5, 44, 18).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("清空"), b -> CompanionUiState.sendUserMessage("清空对话"))
                .dimensions(left + panelW - 98, top + 5, 44, 18).build());
        toggleThinkBtn = this.addDrawableChild(ButtonWidget.builder(
                        Text.literal(CompanionUiState.showReasoning ? "思考:开" : "思考:关"),
                        b -> {
                            CompanionUiState.showReasoning = !CompanionUiState.showReasoning;
                            b.setMessage(Text.literal(CompanionUiState.showReasoning ? "思考:开" : "思考:关"));
                        })
                .dimensions(left + panelW - 160, top + 5, 58, 18).build());

        // 确认栏内联按钮（有待确认请求时才可见）
        confirmYesBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("§a同意 (Y)"),
                        b -> CompanionUiState.sendConfirm(true))
                .dimensions(left + panelW - 122, top + panelH - 58, 56, 18).build());
        confirmNoBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("§c拒绝 (N)"),
                        b -> CompanionUiState.sendConfirm(false))
                .dimensions(left + panelW - 62, top + panelH - 58, 56, 18).build());

        // 底部输入栏
        int inputW = panelW - 68;
        input = new TextFieldWidget(this.textRenderer, left + 8, top + panelH - 28, inputW, 20, Text.literal("输入消息"));
        input.setMaxLength(500);
        input.setPlaceholder(Text.literal("输入指令或聊天（执行中可直接中途纠偏）…"));
        this.addDrawableChild(input);
        this.setInitialFocus(input);

        this.addDrawableChild(ButtonWidget.builder(Text.literal("发送"), b -> submitInput())
                .dimensions(left + panelW - 56, top + panelH - 28, 48, 20).build());
    }

    private void submitInput() {
        if (input == null) return;
        String text = input.getText().trim();
        if (text.isEmpty()) return;
        CompanionUiState.sendUserMessage(text);
        input.setText("");
        scrollPx = Integer.MAX_VALUE;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            submitInput();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int maxScroll = Math.max(0, lastTotalHeight - lastBodyHeight);
        if (scrollPx == Integer.MAX_VALUE) scrollPx = maxScroll;
        scrollPx = Math.max(0, Math.min(maxScroll, scrollPx - (int) (verticalAmount * 22)));
        return true;
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // 覆写 MC 1.21.1 默认的菜单高斯模糊，避免把自绘对话气泡一起糊掉
        ctx.fill(0, 0, this.width, this.height, BG_OVERLAY);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        this.renderBackground(ctx, mouseX, mouseY, delta);

        int panelW = Math.min(460, this.width - 36);
        int panelH = Math.min(340, this.height - 28);
        int left = (this.width - panelW) / 2;
        int top = (this.height - panelH) / 2;

        // 外框与底板
        drawBox(ctx, left, top, panelW, panelH, PANEL_BG, BORDER_OUTER);
        ctx.fill(left + 1, top + 1, left + panelW - 1, top + 28, HEADER_BG);
        ctx.fill(left + 1, top + 28, left + panelW - 1, top + 29, BORDER_OUTER);

        // 抬头：名字 + 动态状态胶囊
        String phase = CompanionUiState.getLivePhase();
        String badge = switch (phase) {
            case "thinking" -> "§d● 思考中 " + CompanionUiState.getLiveTitle();
            case "streaming" -> "§a● 回复中 " + CompanionUiState.getLiveTitle();
            case "" -> "§7● 在线";
            default -> "§e● " + phase;
        };
        ctx.drawTextWithShadow(this.textRenderer, "§f§lAI 伙伴对话  " + badge, left + 10, top + 10, 0xFFFFFF);

        boolean hasConfirm = CompanionUiState.hasPendingConfirm();
        if (confirmYesBtn != null) confirmYesBtn.visible = hasConfirm;
        if (confirmNoBtn != null) confirmNoBtn.visible = hasConfirm;

        int footerReserve = hasConfirm ? 64 : 36;
        int bodyTop = top + 34;
        int bodyBottom = top + panelH - footerReserve;
        lastBodyHeight = Math.max(40, bodyBottom - bodyTop);

        // 绘制气泡历史
        List<CompanionUiState.Bubble> bubbles = CompanionUiState.snapshotBubbles();
        int maxBubbleW = (int) (panelW * 0.72);
        int yCursor = 0;

        // 先测算总高度，保证自动滚到底
        int measured = computeContentHeight(bubbles, maxBubbleW, phase);
        lastTotalHeight = measured;
        int maxScroll = Math.max(0, measured - lastBodyHeight);
        if (scrollPx > maxScroll) scrollPx = maxScroll;

        ctx.enableScissor(left + 4, bodyTop, left + panelW - 4, bodyBottom);
        int drawY = bodyTop - scrollPx;

        if (bubbles.isEmpty() && phase.isEmpty()) {
            ctx.drawCenteredTextWithShadow(this.textRenderer,
                    "§7还没有对话记录，直接输入需求或按住 V 语音吧",
                    left + panelW / 2, bodyTop + lastBodyHeight / 2 - 4, 0xAAAAAA);
        }

        for (CompanionUiState.Bubble b : bubbles) {
            int pad = 6;
            List<OrderedText> lines = this.textRenderer.wrapLines(Text.literal(b.text()), maxBubbleW - pad * 2);
            List<OrderedText> thinkLines = (CompanionUiState.showReasoning && !b.fromUser() && !b.reasoning().isBlank())
                    ? this.textRenderer.wrapLines(Text.literal("§d💭 " + shorten(b.reasoning(), 180)), maxBubbleW - pad * 2)
                    : List.of();
            int bw = computeBubbleWidth(lines, thinkLines, b.sender(), pad, maxBubbleW);
            int bh = 12 + (lines.size() + thinkLines.size()) * 11 + pad * 2;

            int bx = b.fromUser() ? (left + panelW - 10 - bw) : (left + 10);
            if (drawY + bh >= bodyTop && drawY <= bodyBottom) {
                int bg = b.fromUser() ? BUBBLE_USER_BG : BUBBLE_AI_BG;
                int bd = b.fromUser() ? BUBBLE_USER_BORDER : BUBBLE_AI_BORDER;
                drawBox(ctx, bx, drawY, bw, bh, bg, bd);
                ctx.drawTextWithShadow(this.textRenderer,
                        (b.fromUser() ? "§b" : "§a") + b.sender() + " §8" + b.time(),
                        bx + pad, drawY + 4, 0xFFFFFF);
                int ly = drawY + 16;
                for (OrderedText line : thinkLines) {
                    ctx.drawTextWithShadow(this.textRenderer, line, bx + pad, ly, 0xD8B4FE);
                    ly += 11;
                }
                for (OrderedText line : lines) {
                    ctx.drawTextWithShadow(this.textRenderer, line, bx + pad, ly, 0xE6EDF3);
                    ly += 11;
                }
            }
            drawY += bh + 6;
            yCursor += bh + 6;
        }

        // 活跃流式卡片
        if (!phase.isEmpty()) {
            String preview = CompanionUiState.getLivePreview();
            String msg = ("thinking".equals(phase) ? "§d💭 思考中: " : "§7正在输出: ")
                    + (preview == null || preview.isBlank() ? "…" : preview);
            List<OrderedText> liveLines = this.textRenderer.wrapLines(Text.literal(msg), maxBubbleW - 12);
            int lh = liveLines.size() * 11 + 12;
            if (drawY + lh >= bodyTop && drawY <= bodyBottom) {
                drawBox(ctx, left + 10, drawY, maxBubbleW, lh, 0xFF1A1728, 0xFF7E57C2);
                int ly = drawY + 6;
                for (OrderedText l : liveLines) {
                    ctx.drawTextWithShadow(this.textRenderer, l, left + 16, ly, 0xEDE9FE);
                    ly += 11;
                }
            }
        }
        ctx.disableScissor();

        // 若有待确认卡片，画在输入框上方
        if (hasConfirm) {
            int barTop = top + panelH - 61;
            drawBox(ctx, left + 6, barTop, panelW - 12, 24, 0xFF281F10, 0xFFE69F00);
            String prompt = shorten(CompanionUiState.getConfirmPrompt(), 44);
            ctx.drawTextWithShadow(this.textRenderer, "§e⚠ " + prompt, left + 12, barTop + 7, 0xFFFFFF);
            int progW = (int) ((panelW - 14) * CompanionUiState.getConfirmProgress());
            ctx.fill(left + 7, barTop + 21, left + 7 + progW, barTop + 23, 0xFFE69F00);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    private int computeContentHeight(List<CompanionUiState.Bubble> bubbles, int maxBubbleW, String phase) {
        int h = 4;
        for (CompanionUiState.Bubble b : bubbles) {
            List<OrderedText> lines = this.textRenderer.wrapLines(Text.literal(b.text()), maxBubbleW - 12);
            List<OrderedText> thinkLines = (CompanionUiState.showReasoning && !b.fromUser() && !b.reasoning().isBlank())
                    ? this.textRenderer.wrapLines(Text.literal("§d💭 " + shorten(b.reasoning(), 180)), maxBubbleW - 12)
                    : List.of();
            h += 12 + (lines.size() + thinkLines.size()) * 11 + 12 + 6;
        }
        if (!phase.isEmpty()) {
            String preview = CompanionUiState.getLivePreview();
            String msg = ("thinking".equals(phase) ? "§d💭 思考中: " : "§7正在输出: ")
                    + (preview == null || preview.isBlank() ? "…" : preview);
            int l = this.textRenderer.wrapLines(Text.literal(msg), maxBubbleW - 12).size();
            h += l * 11 + 18;
        }
        return h;
    }

    private int computeBubbleWidth(List<OrderedText> lines, List<OrderedText> thinkLines,
                                   String sender, int pad, int maxW) {
        int w = this.textRenderer.getWidth(sender + " 00:00") + pad * 2 + 8;
        for (OrderedText l : lines) w = Math.max(w, this.textRenderer.getWidth(l) + pad * 2 + 4);
        for (OrderedText l : thinkLines) w = Math.max(w, this.textRenderer.getWidth(l) + pad * 2 + 4);
        return Math.min(maxW, Math.max(96, w));
    }

    private static void drawBox(DrawContext ctx, int x, int y, int w, int h, int bg, int border) {
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.fill(x, y, x + w, y + 1, border);
        ctx.fill(x, y + h - 1, x + w, y + h, border);
        ctx.fill(x, y, x + 1, y + h, border);
        ctx.fill(x + w - 1, y, x + w, y + h, border);
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
