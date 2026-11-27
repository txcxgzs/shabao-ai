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

import cn.shabaoai.companion.ai.mcp.McpClientManager;
import cn.shabaoai.companion.config.ModConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 沙包 AI 现代对话面板（按下 G 键打开）。
 *
 * <p>采用 Telegram Desktop 双栏版式 + Minecraft 深色玻璃方角美学：
 * 左侧为同伴名片/实时状态/快捷指令栏，右侧为分组气泡对话流、左侧思考引用块、
 * 内联危险动作确认卡与无原生灰框扁平输入栏。
 */
public final class CompanionChatScreen extends Screen {

    private static final String[] QUICK_PROMPTS = {"跟我走", "停下等我", "附近勘察", "查沙包设定"};
    private static final String[] QUICK_COMMANDS = {"跟我走", "停下等我", "扫描周围环境有什么", "请用MCP工具查询一下沙包设定"};

    private TextFieldWidget input;
    private int scrollPx = 0;
    private int maxScrollPx = 0;
    private boolean stickToBottom = true;
    private String lastSentText = "";
    private final List<ShabaoUiStyle.ActionZone> clickZones = new ArrayList<>();

    // 布局几何（随窗口自适应夹紧）
    private int panelX, panelY, panelW, panelH;
    private int railW, chatX, chatW;
    private int composerY, composerH = 26;
    private int inputBoxX, inputBoxY, inputBoxW, inputBoxH = 18;
    private int listY, listBottom, listH;

    public CompanionChatScreen() {
        super(Text.literal("沙包 AI 对话"));
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();

        String prev = input != null ? input.getText() : "";
        input = new TextFieldWidget(this.textRenderer,
                inputBoxX + 5, inputBoxY + 5,
                Math.max(40, inputBoxW - 10), 12,
                Text.literal("说点什么..."));
        input.setMaxLength(500);
        input.setDrawsBackground(false);
        input.setEditableColor(ShabaoUiStyle.TEXT_PRIMARY);
        input.setText(prev);
        this.addDrawableChild(input);
        this.setInitialFocus(input);
    }

    private void computeLayout() {
        panelW = Math.min(404, Math.max(296, this.width - 24));
        panelH = Math.min(266, Math.max(206, this.height - 20));
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        railW = panelW >= 340 ? 132 : 0;
        chatX = panelX + railW;
        chatW = panelW - railW;

        composerY = panelY + panelH - composerH;
        inputBoxX = chatX + 8;
        inputBoxY = composerY + 4;
        inputBoxW = Math.max(60, chatW - 56);
    }

    private void sendCurrentInput() {
        if (input == null) return;
        String text = input.getText();
        if (text == null || text.isBlank()) return;
        String trimmed = text.trim();
        lastSentText = trimmed;
        CompanionUiState.sendUserMessage(trimmed);
        input.setText("");
        stickToBottom = true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && input != null && input.isFocused()) {
            sendCurrentInput();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP && input != null && input.isFocused()
                && input.getText().isBlank() && !lastSentText.isEmpty()) {
            input.setText(lastSentText);
            input.setCursorToEnd(false);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (ShabaoUiStyle.ActionZone zone : clickZones) {
                if (zone.rect().contains(mouseX, mouseY)) {
                    zone.action().run();
                    return true;
                }
            }
            // 点击输入条内任意区域聚焦输入框
            if (mouseX >= inputBoxX && mouseX < inputBoxX + inputBoxW
                    && mouseY >= inputBoxY && mouseY < inputBoxY + inputBoxH && input != null) {
                this.setFocused(input);
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX >= chatX && mouseX <= chatX + chatW && mouseY >= listY && mouseY <= listBottom) {
            scrollPx -= (int) Math.round(verticalAmount * 22);
            scrollPx = Math.max(0, Math.min(maxScrollPx, scrollPx));
            stickToBottom = (maxScrollPx - scrollPx) <= 10;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // 覆盖 MC 1.21.1 原生菜单模糊，使用简洁半透深色遮罩突出清晰方角面板
        context.fill(0, 0, this.width, this.height, ShabaoUiStyle.SCRIM_BG);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        computeLayout();
        clickZones.clear();

        this.renderBackground(ctx, mouseX, mouseY, delta);

        // 主窗口底板 + 1px 方角描边
        ShabaoUiStyle.box(ctx, panelX, panelY, panelW, panelH, ShabaoUiStyle.PANEL_BG, ShabaoUiStyle.BORDER_OUTER);

        String companionName = ModConfig.get().companionName;
        if (companionName == null || companionName.isBlank()) companionName = "沙包";
        List<CompanionUiState.Bubble> bubbles = CompanionUiState.snapshotBubbles();

        // 左栏：Telegram 同伴卡片 + 状态 + 快捷指令
        if (railW > 0) {
            renderSidebar(ctx, mouseX, mouseY, companionName, bubbles);
            ShabaoUiStyle.vline(ctx, panelX + railW, panelY + 1, panelH - 2, ShabaoUiStyle.DIVIDER);
        }

        // 右栏顶栏
        renderChatHeader(ctx, mouseX, mouseY, companionName);

        // 确认条与消息视口下边界计算
        int confirmH = CompanionUiState.hasPendingConfirm() ? 36 : 0;
        listY = panelY + ShabaoUiStyle.HEADER_H + 1;
        listBottom = composerY - confirmH - 1;
        listH = Math.max(30, listBottom - listY);

        // 对话视口与气泡渲染
        renderChatMessages(ctx, companionName, bubbles);

        // 内联危险动作确认条（若有）
        if (confirmH > 0) {
            renderConfirmStrip(ctx, mouseX, mouseY, composerY - confirmH);
        }

        // 底部扁平输入栏
        renderComposer(ctx, mouseX, mouseY);

        // 仅渲染输入框本身（无原版白框）
        if (input != null) {
            input.render(ctx, mouseX, mouseY, delta);
        }
    }

    private void renderSidebar(DrawContext ctx, int mx, int my, String companionName,
                               List<CompanionUiState.Bubble> bubbles) {
        int sx = panelX + 1;
        int sw = railW - 1;

        // 左栏抬头（与右栏等高 HEADER_H）
        ctx.fill(sx, panelY + 1, sx + sw, panelY + ShabaoUiStyle.HEADER_H, ShabaoUiStyle.HEADER_BG);
        ctx.drawText(this.textRenderer, "沙包 AI", sx + 8, panelY + 11, ShabaoUiStyle.TEXT_PRIMARY, false);
        int mcpCount = McpClientManager.get().toolCount();
        String mcpBadge = mcpCount > 0 ? ("MCP " + mcpCount) : "LOCAL";
        int badgeColor = mcpCount > 0 ? ShabaoUiStyle.SUCCESS : ShabaoUiStyle.TEXT_MUTED;
        int bw = this.textRenderer.getWidth(mcpBadge) + 8;
        ShabaoUiStyle.box(ctx, sx + sw - bw - 6, panelY + 8, bw, 14,
                ShabaoUiStyle.SIDEBAR_BG, ShabaoUiStyle.BORDER_SUBTLE);
        ctx.drawText(this.textRenderer, mcpBadge, sx + sw - bw - 2, panelY + 11, badgeColor, false);

        ShabaoUiStyle.hline(ctx, sx, panelY + ShabaoUiStyle.HEADER_H, sw, ShabaoUiStyle.DIVIDER);

        // 左栏主体底色
        ctx.fill(sx, panelY + ShabaoUiStyle.HEADER_H + 1, sx + sw, panelY + panelH - 1, ShabaoUiStyle.SIDEBAR_BG);

        // 选中同伴槽位（左缘 2px 强调条 + 高亮背景）
        int slotY = panelY + ShabaoUiStyle.HEADER_H + 1;
        int slotH = 38;
        ctx.fill(sx, slotY, sx + sw, slotY + slotH, ShabaoUiStyle.SELECTED_ROW);
        ctx.fill(sx, slotY, sx + 2, slotY + slotH, ShabaoUiStyle.ACCENT);

        ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), sx + 7, slotY + 7, 24, ShabaoUiStyle.ACCENT);

        String lastTime = bubbles.isEmpty() ? "" : bubbles.get(bubbles.size() - 1).time();
        int nameX = sx + 36;
        int nameMaxW = Math.max(24, sw - 42 - this.textRenderer.getWidth(lastTime) - 4);
        String nameCut = ellipsize(companionName, nameMaxW);
        ctx.drawText(this.textRenderer, nameCut, nameX, slotY + 7, ShabaoUiStyle.TEXT_PRIMARY, false);
        if (!lastTime.isEmpty()) {
            ctx.drawText(this.textRenderer, lastTime, sx + sw - this.textRenderer.getWidth(lastTime) - 6,
                    slotY + 7, ShabaoUiStyle.TEXT_MUTED, false);
        }

        String preview = bubbles.isEmpty()
                ? "点击右侧开始聊天"
                : bubbles.get(bubbles.size() - 1).text().replace('\n', ' ');
        ctx.drawText(this.textRenderer, ellipsize(preview, sw - 42), nameX, slotY + 20, ShabaoUiStyle.TEXT_SECONDARY, false);

        int y = slotY + slotH;
        ShabaoUiStyle.hline(ctx, sx, y, sw, ShabaoUiStyle.DIVIDER);
        y += 6;

        // 实时状态摘要
        String phase = CompanionUiState.getLivePhase();
        int pColor = ShabaoUiStyle.phaseColor(phase);
        String pText = ShabaoUiStyle.phaseLabel(phase, CompanionUiState.getLiveTitle(), CompanionUiState.getLiveDurationMs());
        ctx.drawText(this.textRenderer, ellipsize(pText, sw - 14), sx + 8, y, pColor, false);
        y += 13;

        String mcpLine = mcpCount > 0 ? ("⚙ MCP 已挂载 " + mcpCount + " 项") : "⚙ MCP 未配置";
        ctx.drawText(this.textRenderer, ellipsize(mcpLine, sw - 14), sx + 8, y, ShabaoUiStyle.TEXT_MUTED, false);
        y += 14;

        ShabaoUiStyle.hline(ctx, sx, y, sw, ShabaoUiStyle.DIVIDER);
        y += 6;

        // 快捷指令列表
        ctx.drawText(this.textRenderer, "快捷指令", sx + 8, y, ShabaoUiStyle.TEXT_MUTED, false);
        y += 12;

        for (int i = 0; i < QUICK_PROMPTS.length; i++) {
            if (y + 18 >= panelY + panelH - 4) break;
            String label = QUICK_PROMPTS[i];
            String cmd = QUICK_COMMANDS[i];
            boolean hovered = mx >= sx + 4 && mx < sx + sw - 4 && my >= y && my < y + 17;
            if (hovered) {
                ctx.fill(sx + 4, y, sx + sw - 4, y + 17, ShabaoUiStyle.HOVER_ROW);
            }
            ctx.drawText(this.textRenderer, "› " + label, sx + 9, y + 4,
                    hovered ? ShabaoUiStyle.TEXT_PRIMARY : ShabaoUiStyle.TEXT_SECONDARY, false);
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    new ShabaoUiStyle.Rect(sx + 4, y, sw - 8, 17),
                    () -> {
                        lastSentText = cmd;
                        CompanionUiState.sendUserMessage(cmd);
                        stickToBottom = true;
                    }));
            y += 18;
        }
    }

    private void renderChatHeader(DrawContext ctx, int mx, int my, String companionName) {
        int hx = chatX + (railW > 0 ? 1 : 1);
        int hw = chatW - (railW > 0 ? 2 : 2);
        ctx.fill(hx, panelY + 1, hx + hw, panelY + ShabaoUiStyle.HEADER_H, ShabaoUiStyle.HEADER_BG);
        ShabaoUiStyle.hline(ctx, hx, panelY + ShabaoUiStyle.HEADER_H, hw, ShabaoUiStyle.DIVIDER);

        // 右侧控制按钮（自右向左排布，永不与标题碰撞）
        int btnY = panelY + 7;
        int btnH = 16;
        int rx = chatX + chatW - 7;

        // [×] 关闭
        rx -= 16;
        ShabaoUiStyle.Rect closeRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, rx, btnY, 16, btnH,
                "×", mx, my, 0, ShabaoUiStyle.HOVER_ROW, 0, ShabaoUiStyle.BORDER_SUBTLE, ShabaoUiStyle.TEXT_SECONDARY);
        clickZones.add(new ShabaoUiStyle.ActionZone(closeRect, this::close));
        rx -= 4;

        // [急停]
        rx -= 30;
        ShabaoUiStyle.Rect stopRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, rx, btnY, 30, btnH,
                "急停", mx, my,
                ShabaoUiStyle.DANGER_SOFT, 0xFF5A2527,
                ShabaoUiStyle.DANGER, ShabaoUiStyle.DANGER,
                0xFFFFA5A0);
        clickZones.add(new ShabaoUiStyle.ActionZone(stopRect, () -> {
            CompanionUiState.sendUserMessage("stop");
            stickToBottom = true;
        }));
        rx -= 4;

        // [清空]
        rx -= 28;
        ShabaoUiStyle.Rect clearRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, rx, btnY, 28, btnH,
                "清空", mx, my,
                ShabaoUiStyle.SIDEBAR_BG, ShabaoUiStyle.HOVER_ROW,
                ShabaoUiStyle.BORDER_SUBTLE, ShabaoUiStyle.BORDER_OUTER,
                ShabaoUiStyle.TEXT_SECONDARY);
        clickZones.add(new ShabaoUiStyle.ActionZone(clearRect, () -> CompanionUiState.sendUserMessage("清空对话")));
        rx -= 4;

        // [思考] 开关
        boolean rOn = CompanionUiState.showReasoning;
        rx -= 28;
        ShabaoUiStyle.Rect thinkRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, rx, btnY, 28, btnH,
                "思考", mx, my,
                rOn ? ShabaoUiStyle.ACCENT_SOFT : ShabaoUiStyle.SIDEBAR_BG, ShabaoUiStyle.HOVER_ROW,
                rOn ? ShabaoUiStyle.ACCENT : ShabaoUiStyle.BORDER_SUBTLE, ShabaoUiStyle.ACCENT,
                rOn ? ShabaoUiStyle.TEXT_PRIMARY : ShabaoUiStyle.TEXT_MUTED);
        clickZones.add(new ShabaoUiStyle.ActionZone(thinkRect, () ->
                CompanionUiState.showReasoning = !CompanionUiState.showReasoning));

        // 左侧头像 + 同伴名称 + 实时状态副标题
        ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), chatX + 9, panelY + 6, 18, ShabaoUiStyle.BORDER_OUTER);
        int textLeft = chatX + 33;
        int maxTitleW = Math.max(30, rx - textLeft - 6);
        ctx.drawText(this.textRenderer, ellipsize(companionName, maxTitleW), textLeft, panelY + 5,
                ShabaoUiStyle.TEXT_PRIMARY, false);

        String sub = ShabaoUiStyle.phaseLabel(
                CompanionUiState.getLivePhase(),
                CompanionUiState.getLiveTitle(),
                CompanionUiState.getLiveDurationMs());
        int subColor = ShabaoUiStyle.phaseColor(CompanionUiState.getLivePhase());
        ctx.drawText(this.textRenderer, ellipsize(sub, maxTitleW), textLeft, panelY + 16, subColor, false);
    }

    private void renderChatMessages(DrawContext ctx, String companionName, List<CompanionUiState.Bubble> bubbles) {
        int contentMaxW = Math.max(96, chatW - 70);
        Identifier companionSkin = ShabaoUiStyle.companionSkin();
        Identifier playerSkin = ShabaoUiStyle.playerSkin(this.client);

        // 先度量全部元素总高度以精准控制滚动条
        List<RenderedBlock> blocks = new ArrayList<>();
        int totalH = 8;

        // 顶部日期/会话胶囊
        String datePill = "今天 · 与" + companionName + "对话中";
        totalH += 20;

        if (bubbles.isEmpty()) {
            totalH += 72;
        } else {
            for (int i = 0; i < bubbles.size(); i++) {
                CompanionUiState.Bubble b = bubbles.get(i);
                boolean firstInGroup = (i == 0) || (bubbles.get(i - 1).fromUser() != b.fromUser());
                if (i > 0) {
                    totalH += firstInGroup ? ShabaoUiStyle.BLOCK_GAP : ShabaoUiStyle.RUN_GAP;
                }

                // 思考过程引用块
                List<OrderedText> rLines = List.of();
                int thoughtH = 0;
                if (!b.fromUser() && CompanionUiState.showReasoning
                        && b.reasoning() != null && !b.reasoning().isBlank()) {
                    rLines = wrapText(b.reasoning(), contentMaxW - 14);
                    if (!rLines.isEmpty()) {
                        thoughtH = 12 + rLines.size() * ShabaoUiStyle.LINE_H + 4;
                        totalH += thoughtH + 3;
                    }
                }

                // 气泡正文 + 右下角时间戳布局
                int innerMaxW = Math.max(48, contentMaxW - ShabaoUiStyle.PAD_H * 2);
                List<OrderedText> bodyLines = wrapText(b.text(), innerMaxW);
                if (bodyLines.isEmpty()) {
                    bodyLines = List.of(Text.literal(" ").asOrderedText());
                }
                int textMaxLineW = 0;
                for (OrderedText line : bodyLines) {
                    textMaxLineW = Math.max(textMaxLineW, this.textRenderer.getWidth(line));
                }
                String timeStr = b.time() == null ? "" : b.time();
                int timeW = timeStr.isEmpty() ? 0 : this.textRenderer.getWidth(timeStr);
                int lastLineW = this.textRenderer.getWidth(bodyLines.get(bodyLines.size() - 1));
                boolean timeInline = !timeStr.isEmpty() && (lastLineW + 8 + timeW <= innerMaxW);

                int bubbleInnerW = timeInline
                        ? Math.max(textMaxLineW, lastLineW + 8 + timeW)
                        : Math.max(textMaxLineW, timeW);
                int bubbleW = Math.max(36, Math.min(contentMaxW, bubbleInnerW + ShabaoUiStyle.PAD_H * 2));
                int bubbleH = ShabaoUiStyle.PAD_V * 2
                        + bodyLines.size() * ShabaoUiStyle.LINE_H
                        + (timeInline || timeStr.isEmpty() ? 0 : 9);
                bubbleH = Math.max(ShabaoUiStyle.AV_SIZE, bubbleH);

                blocks.add(new RenderedBlock(b, firstInGroup, rLines, thoughtH, bodyLines, timeStr, timeInline, bubbleW, bubbleH));
                totalH += bubbleH;
            }
        }

        // 底部实时思考/流式输出预览条
        String livePhase = CompanionUiState.getLivePhase();
        boolean showLive = "thinking".equals(livePhase) || "streaming".equals(livePhase);
        List<OrderedText> liveLines = List.of();
        int liveH = 0;
        if (showLive) {
            String preview = CompanionUiState.getLivePreview();
            String liveTxt = (preview != null && !preview.isBlank())
                    ? preview
                    : ("thinking".equals(livePhase) ? "正在梳理思路…" : "正在生成回复…");
            liveLines = wrapText(liveTxt, contentMaxW - 22);
            liveH = 14 + liveLines.size() * ShabaoUiStyle.LINE_H + 6;
            totalH += ShabaoUiStyle.BLOCK_GAP + liveH;
        }
        totalH += 8;

        maxScrollPx = Math.max(0, totalH - listH);
        if (stickToBottom) {
            scrollPx = maxScrollPx;
        } else {
            scrollPx = Math.max(0, Math.min(maxScrollPx, scrollPx));
        }

        ctx.enableScissor(chatX + 1, listY, chatX + chatW - 1, listBottom);

        int cursorY = listY + 6 - scrollPx;

        // 1. 顶部居中服务胶囊
        int pillW = this.textRenderer.getWidth(datePill) + 14;
        int pillX = chatX + (chatW - pillW) / 2;
        ShabaoUiStyle.box(ctx, pillX, cursorY, pillW, 14, ShabaoUiStyle.SERVICE_PILL_BG, ShabaoUiStyle.SERVICE_PILL_BORDER);
        ctx.drawText(this.textRenderer, datePill, pillX + 7, cursorY + 3, ShabaoUiStyle.TEXT_SECONDARY, false);
        cursorY += 20;

        // 2. 空态卡片或气泡流
        if (blocks.isEmpty()) {
            int cy = listY + Math.max(26, (listH - 54) / 2);
            ShabaoUiStyle.drawSkinHead(ctx, companionSkin, chatX + chatW / 2 - 12, cy, 24, ShabaoUiStyle.ACCENT);
            String hi = "和 " + companionName + " 打个招呼吧";
            ctx.drawText(this.textRenderer, hi, chatX + (chatW - this.textRenderer.getWidth(hi)) / 2,
                    cy + 30, ShabaoUiStyle.TEXT_PRIMARY, false);
            String tip = "在下方输入指令，或点击左侧快捷指令";
            ctx.drawText(this.textRenderer, tip, chatX + (chatW - this.textRenderer.getWidth(tip)) / 2,
                    cy + 43, ShabaoUiStyle.TEXT_MUTED, false);
        } else {
            for (int i = 0; i < blocks.size(); i++) {
                RenderedBlock blk = blocks.get(i);
                if (i > 0) {
                    cursorY += blk.firstInGroup ? ShabaoUiStyle.BLOCK_GAP : ShabaoUiStyle.RUN_GAP;
                }
                CompanionUiState.Bubble b = blk.bubble;

                if (!b.fromUser()) {
                    int avX = chatX + 8;
                    int bubX = avX + ShabaoUiStyle.AV_SIZE + ShabaoUiStyle.AV_GAP;

                    // 思考过程引用块（左紫竖线 + 极淡底）
                    if (blk.thoughtH > 0) {
                        int tx = bubX;
                        int tw = Math.min(contentMaxW, blk.bubbleW + 30);
                        tw = Math.max(tw, 110);
                        ctx.fill(tx, cursorY, tx + tw, cursorY + blk.thoughtH, ShabaoUiStyle.THOUGHT_BG);
                        ctx.fill(tx, cursorY, tx + ShabaoUiStyle.TRACE_BAR_W, cursorY + blk.thoughtH, ShabaoUiStyle.THOUGHT_BAR);
                        ctx.drawText(this.textRenderer, "思考过程", tx + 7, cursorY + 3, ShabaoUiStyle.THOUGHT_BAR, false);
                        int ry = cursorY + 13;
                        for (OrderedText rl : blk.thoughtLines) {
                            ctx.drawText(this.textRenderer, rl, tx + 7, ry, ShabaoUiStyle.TEXT_SECONDARY, false);
                            ry += ShabaoUiStyle.LINE_H;
                        }
                        cursorY += blk.thoughtH + 3;
                    }

                    // 头像贴底对齐组首气泡底缘（Telegram 视觉锚点）
                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawSkinHead(ctx, companionSkin,
                                avX, cursorY + blk.bubbleH - ShabaoUiStyle.AV_SIZE,
                                ShabaoUiStyle.AV_SIZE, ShabaoUiStyle.AI_BUBBLE_BORDER);
                    }

                    // AI 气泡框 + 左下角像素尾巴
                    ShabaoUiStyle.box(ctx, bubX, cursorY, blk.bubbleW, blk.bubbleH,
                            ShabaoUiStyle.AI_BUBBLE_BG, ShabaoUiStyle.AI_BUBBLE_BORDER);
                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawBubbleTail(ctx, bubX, cursorY + blk.bubbleH, false,
                                ShabaoUiStyle.AI_BUBBLE_BG, ShabaoUiStyle.AI_BUBBLE_BORDER);
                    }

                    int ty = cursorY + ShabaoUiStyle.PAD_V;
                    for (OrderedText line : blk.bodyLines) {
                        ctx.drawText(this.textRenderer, line, bubX + ShabaoUiStyle.PAD_H, ty,
                                ShabaoUiStyle.TEXT_PRIMARY, false);
                        ty += ShabaoUiStyle.LINE_H;
                    }
                    if (!blk.time.isEmpty()) {
                        int tw = this.textRenderer.getWidth(blk.time);
                        int timeX = bubX + blk.bubbleW - ShabaoUiStyle.PAD_H - tw;
                        int timeY = blk.timeInline
                                ? cursorY + ShabaoUiStyle.PAD_V + (blk.bodyLines.size() - 1) * ShabaoUiStyle.LINE_H
                                : cursorY + blk.bubbleH - ShabaoUiStyle.PAD_V - 8;
                        ctx.drawText(this.textRenderer, blk.time, timeX, timeY, ShabaoUiStyle.TEXT_MUTED, false);
                    }
                } else {
                    int avX = chatX + chatW - 10 - ShabaoUiStyle.AV_SIZE;
                    int bubX = avX - ShabaoUiStyle.AV_GAP - blk.bubbleW;

                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawSkinHead(ctx, playerSkin,
                                avX, cursorY + blk.bubbleH - ShabaoUiStyle.AV_SIZE,
                                ShabaoUiStyle.AV_SIZE, ShabaoUiStyle.USER_BUBBLE_BORDER);
                    }

                    // 玩家气泡框 + 右下角像素尾巴
                    ShabaoUiStyle.box(ctx, bubX, cursorY, blk.bubbleW, blk.bubbleH,
                            ShabaoUiStyle.USER_BUBBLE_BG, ShabaoUiStyle.USER_BUBBLE_BORDER);
                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawBubbleTail(ctx, bubX + blk.bubbleW, cursorY + blk.bubbleH, true,
                                ShabaoUiStyle.USER_BUBBLE_BG, ShabaoUiStyle.USER_BUBBLE_BORDER);
                    }

                    int ty = cursorY + ShabaoUiStyle.PAD_V;
                    for (OrderedText line : blk.bodyLines) {
                        ctx.drawText(this.textRenderer, line, bubX + ShabaoUiStyle.PAD_H, ty,
                                ShabaoUiStyle.TEXT_PRIMARY, false);
                        ty += ShabaoUiStyle.LINE_H;
                    }
                    if (!blk.time.isEmpty()) {
                        int tw = this.textRenderer.getWidth(blk.time);
                        int timeX = bubX + blk.bubbleW - ShabaoUiStyle.PAD_H - tw;
                        int timeY = blk.timeInline
                                ? cursorY + ShabaoUiStyle.PAD_V + (blk.bodyLines.size() - 1) * ShabaoUiStyle.LINE_H
                                : cursorY + blk.bubbleH - ShabaoUiStyle.PAD_V - 8;
                        ctx.drawText(this.textRenderer, blk.time, timeX, timeY, ShabaoUiStyle.TEXT_SECONDARY, false);
                    }
                }
                cursorY += blk.bubbleH;
            }
        }

        // 3. 实时脉冲条
        if (showLive) {
            cursorY += ShabaoUiStyle.BLOCK_GAP;
            int lx = chatX + 8 + ShabaoUiStyle.AV_SIZE + ShabaoUiStyle.AV_GAP;
            int lw = Math.min(contentMaxW, chatW - 44);
            int barCol = ShabaoUiStyle.phaseColor(livePhase);
            ctx.fill(lx, cursorY, lx + lw, cursorY + liveH, ShabaoUiStyle.THOUGHT_BG);
            ctx.fill(lx, cursorY, lx + ShabaoUiStyle.TRACE_BAR_W, cursorY + liveH, barCol);

            int dots = (int) ((System.currentTimeMillis() / 320L) % 4L);
            String title = ("thinking".equals(livePhase) ? "正在思考" : "正在回复") + ".".repeat(dots);
            ctx.drawText(this.textRenderer, title, lx + 7, cursorY + 3, barCol, false);
            int ly = cursorY + 14;
            for (OrderedText line : liveLines) {
                ctx.drawText(this.textRenderer, line, lx + 7, ly, ShabaoUiStyle.TEXT_SECONDARY, false);
                ly += ShabaoUiStyle.LINE_H;
            }
        }

        ctx.disableScissor();

        // 右侧 2px 极简滚动拇指
        if (maxScrollPx > 0) {
            int trackH = Math.max(16, listH - 6);
            int thumbH = Math.max(14, (int) ((float) listH / Math.max(listH, totalH) * trackH));
            int thumbY = listY + 3 + (int) ((float) scrollPx / maxScrollPx * (trackH - thumbH));
            ctx.fill(chatX + chatW - 4, thumbY, chatX + chatW - 2, thumbY + thumbH, ShabaoUiStyle.ACCENT);
        }
    }

    private void renderConfirmStrip(DrawContext ctx, int mx, int my, int y) {
        int x = chatX + 6;
        int w = chatW - 12;
        int h = 33;
        ShabaoUiStyle.box(ctx, x, y, w, h, ShabaoUiStyle.WARNING_SOFT, ShabaoUiStyle.WARNING);
        ctx.fill(x + 1, y + 1, x + 3, y + h - 1, ShabaoUiStyle.WARNING);

        // 右侧两个扁平 [Y 同意] / [N 拒绝] 按钮
        int btnY = y + 8;
        ShabaoUiStyle.Rect noRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, x + w - 40, btnY, 34, 16,
                "N 拒绝", mx, my,
                ShabaoUiStyle.DANGER_SOFT, 0xFF5D2628,
                ShabaoUiStyle.DANGER, ShabaoUiStyle.DANGER, 0xFFFFB2AD);
        ShabaoUiStyle.Rect yesRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer, x + w - 78, btnY, 34, 16,
                "Y 同意", mx, my,
                ShabaoUiStyle.SUCCESS_SOFT, 0xFF284F32,
                ShabaoUiStyle.SUCCESS, ShabaoUiStyle.SUCCESS, 0xFFA6F2B0);
        clickZones.add(new ShabaoUiStyle.ActionZone(yesRect, () -> CompanionUiState.sendConfirm(true)));
        clickZones.add(new ShabaoUiStyle.ActionZone(noRect, () -> CompanionUiState.sendConfirm(false)));

        int maxTextW = Math.max(40, w - 92);
        ctx.drawText(this.textRenderer, ellipsize(CompanionUiState.getConfirmTitle(), maxTextW),
                x + 8, y + 5, ShabaoUiStyle.WARNING, false);
        ctx.drawText(this.textRenderer, ellipsize(CompanionUiState.getConfirmPrompt(), maxTextW),
                x + 8, y + 17, ShabaoUiStyle.TEXT_PRIMARY, false);

        // 底部细倒计时进度条
        float prog = CompanionUiState.getConfirmProgress();
        int barW = Math.max(0, Math.round((w - 2) * prog));
        if (barW > 0) {
            ctx.fill(x + 1, y + h - 2, x + 1 + barW, y + h - 1, ShabaoUiStyle.WARNING);
        }
    }

    private void renderComposer(DrawContext ctx, int mx, int my) {
        int bx = chatX + (railW > 0 ? 1 : 1);
        int bw = chatW - 2;
        ctx.fill(bx, composerY, bx + bw, panelY + panelH - 1, ShabaoUiStyle.HEADER_BG);
        ShabaoUiStyle.hline(ctx, bx, composerY, bw, ShabaoUiStyle.DIVIDER);

        boolean focused = input != null && input.isFocused();
        ShabaoUiStyle.box(ctx, inputBoxX, inputBoxY, inputBoxW, inputBoxH,
                ShabaoUiStyle.INPUT_BAR_BG,
                focused ? ShabaoUiStyle.ACCENT : ShabaoUiStyle.BORDER_OUTER);

        boolean hasText = input != null && !input.getText().isBlank();
        if (input == null || input.getText().isEmpty()) {
            ctx.drawText(this.textRenderer, "给同伴发消息… (Enter 发送)",
                    inputBoxX + 6, inputBoxY + 5, ShabaoUiStyle.TEXT_MUTED, false);
        }
        int sendX = inputBoxX + inputBoxW + 5;
        int sendW = Math.max(32, chatX + chatW - 8 - sendX);
        ShabaoUiStyle.Rect sendRect = ShabaoUiStyle.drawFlatButton(ctx, this.textRenderer,
                sendX, inputBoxY, sendW, inputBoxH, "发送", mx, my,
                hasText ? ShabaoUiStyle.ACCENT : ShabaoUiStyle.INPUT_BAR_BG,
                hasText ? 0xFF72ACFF : ShabaoUiStyle.HOVER_ROW,
                hasText ? ShabaoUiStyle.ACCENT : ShabaoUiStyle.BORDER_OUTER,
                ShabaoUiStyle.ACCENT,
                hasText ? 0xFFFFFFFF : ShabaoUiStyle.TEXT_MUTED);
        clickZones.add(new ShabaoUiStyle.ActionZone(sendRect, this::sendCurrentInput));
    }

    private List<OrderedText> wrapText(String raw, int maxW) {
        List<OrderedText> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        String[] paras = raw.split("\\r?\\n", -1);
        for (String p : paras) {
            if (p.isEmpty()) {
                out.add(Text.literal(" ").asOrderedText());
            } else {
                out.addAll(this.textRenderer.wrapLines(Text.literal(p), Math.max(24, maxW)));
            }
        }
        return out;
    }

    private String ellipsize(String text, int maxW) {
        if (text == null) return "";
        if (maxW <= 8) return "";
        if (this.textRenderer.getWidth(text) <= maxW) return text;
        String trimmed = this.textRenderer.trimToWidth(text, Math.max(4, maxW - this.textRenderer.getWidth("…")));
        return trimmed + "…";
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private record RenderedBlock(
            CompanionUiState.Bubble bubble,
            boolean firstInGroup,
            List<OrderedText> thoughtLines,
            int thoughtH,
            List<OrderedText> bodyLines,
            String time,
            boolean timeInline,
            int bubbleW,
            int bubbleH) {}
}
