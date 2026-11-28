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
import cn.shabaoai.companion.entity.CompanionEntity;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 沙包 AI 对话面板（G 键打开）：
 * 对齐 Telegram Desktop × Numen 双栏布局、12×12 pixelarticons 图标、可点击展开的
 * 思考/工具调用过程条、内置 MCP 工具列表检查页、快捷设置入口、气泡复制与回到底部。
 */
public final class CompanionChatScreen extends Screen {

    private static final String[] QUICK_PROMPTS = {"跟我走", "停下等我", "附近勘察", "查沙包设定"};
    private static final String[] QUICK_COMMANDS = {"跟我走", "停下等我", "扫描周围环境有什么", "请用MCP工具查询一下沙包设定"};
    private static final String[] SPIN = {"|", "/", "-", "\\"};
    private static final long OPEN_MS = 140L;

    private final long openedAtMs = System.currentTimeMillis();
    private TextFieldWidget input;
    private int scrollPx = 0;
    private int maxScrollPx = 0;
    private boolean stickToBottom = true;
    private boolean showingMcpPanel = false;
    private long copyToastUntilMs = 0L;
    private String lastSentText = "";
    private final List<ShabaoUiStyle.ActionZone> clickZones = new ArrayList<>();

    private int panelX, panelY, panelW, panelH;
    private int railW, chatX, chatW;
    private int composerY, composerH = 24;
    private int inputX, inputY, inputW;
    private int listY, listBottom, listH;

    public CompanionChatScreen() {
        super(Text.literal("沙包 AI"));
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();

        String prev = input != null ? input.getText() : "";
        input = new TextFieldWidget(this.textRenderer,
                inputX, inputY, Math.max(40, inputW), 12,
                Text.literal("给沙包发消息"));
        input.setMaxLength(500);
        input.setDrawsBackground(false);
        input.setEditableColor(ShabaoUiStyle.theme().text());
        input.setText(prev);
        this.addDrawableChild(input);
        this.setInitialFocus(input);
    }

    private void computeLayout() {
        panelW = Math.min(396, Math.max(296, this.width - 28));
        panelH = Math.min(258, Math.max(206, this.height - 22));
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        railW = panelW >= 340 ? 128 : 0;
        chatX = panelX + railW;
        chatW = panelW - railW;

        composerY = panelY + panelH - composerH;
        inputX = chatX + 10;
        inputY = composerY + 8;
        inputW = Math.max(50, chatW - 38);
    }

    private void sendCurrentInput() {
        if (input == null) return;
        String text = input.getText();
        if (text == null || text.isBlank()) return;
        String trimmed = text.trim();
        lastSentText = trimmed;
        showingMcpPanel = false;
        CompanionUiState.sendUserMessage(trimmed);
        input.setText("");
        stickToBottom = true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (showingMcpPanel) {
                showingMcpPanel = false;
                return true;
            }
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
            if (!showingMcpPanel && mouseX >= chatX && mouseX < chatX + chatW - 26
                    && mouseY >= composerY && mouseY < composerY + composerH && input != null) {
                this.setFocused(input);
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (!showingMcpPanel && mouseX >= chatX && mouseX <= chatX + chatW && mouseY >= listY && mouseY <= listBottom) {
            scrollPx -= (int) Math.round(verticalAmount * 22);
            scrollPx = Math.max(0, Math.min(maxScrollPx, scrollPx));
            stickToBottom = (maxScrollPx - scrollPx) <= 10;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, this.width, this.height, ShabaoUiStyle.theme().scrim());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        computeLayout();
        clickZones.clear();

        ShabaoUiStyle.Theme th = ShabaoUiStyle.theme();
        if (input != null) {
            input.setVisible(!showingMcpPanel);
            input.setEditableColor(th.text());
        }

        this.renderBackground(ctx, mouseX, mouseY, delta);

        float prog = Math.min(1.0F, (System.currentTimeMillis() - openedAtMs) / (float) OPEN_MS);
        float ease = 1.0F - (float) Math.pow(1.0F - prog, 3.0);
        int dy = Math.round(6.0F * (1.0F - ease));

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, dy, 0);

        ShabaoUiStyle.box(ctx, panelX, panelY, panelW, panelH, th.ground(), th.outerBorder());

        String companionName = ModConfig.get().companionName;
        if (companionName == null || companionName.isBlank()) companionName = "沙包";
        List<CompanionUiState.Bubble> bubbles = CompanionUiState.snapshotBubbles();

        if (railW > 0) {
            renderSidebar(ctx, th, mouseX, mouseY, companionName, bubbles);
            ShabaoUiStyle.vline(ctx, panelX + railW, panelY + 1, panelH - 2, th.divider());
        }

        if (showingMcpPanel) {
            renderMcpInspector(ctx, th, mouseX, mouseY);
        } else {
            renderChatHeader(ctx, th, mouseX, mouseY, companionName);

            int confirmH = CompanionUiState.hasPendingConfirm() ? 36 : 0;
            listY = panelY + ShabaoUiStyle.HEADER_H + 1;
            listBottom = composerY - confirmH - 1;
            listH = Math.max(30, listBottom - listY);

            renderChatMessages(ctx, th, mouseX, mouseY, companionName, bubbles);

            if (confirmH > 0) {
                renderConfirmStrip(ctx, th, mouseX, mouseY, composerY - confirmH);
            }

            renderComposer(ctx, th, mouseX, mouseY);

            if (input != null) {
                input.render(ctx, mouseX, mouseY, delta);
            }
        }

        ctx.getMatrices().pop();

        for (ShabaoUiStyle.ActionZone zone : clickZones) {
            if (zone.tooltip() != null && zone.rect().contains(mouseX, mouseY)) {
                ctx.drawTooltip(this.textRenderer, Text.literal(zone.tooltip()), mouseX, mouseY);
                break;
            }
        }
    }

    private void renderSidebar(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my,
                               String companionName, List<CompanionUiState.Bubble> bubbles) {
        int sx = panelX + 1;
        int sw = railW - 1;

        ctx.fill(sx, panelY + 1, sx + sw, panelY + panelH - 1, th.band());

        // 左栏顶条：标题 + 设置齿轮 + 日夜切换
        ctx.drawText(this.textRenderer, "沙包 AI", sx + 9, panelY + 10, th.text(), false);
        ShabaoUiStyle.Rect themeRect = ShabaoUiStyle.drawGhostSprite(ctx,
                sx + sw - 22, panelY + 5, 18,
                th.dark() ? ShabaoUiStyle.ICON_SUN : ShabaoUiStyle.ICON_MOON,
                th.textDim(), th.accent(), th, mx, my);
        clickZones.add(new ShabaoUiStyle.ActionZone(themeRect, () -> ShabaoUiStyle.darkMode = !ShabaoUiStyle.darkMode,
                th.dark() ? "切换日间主题" : "切换夜间主题"));

        ShabaoUiStyle.Rect settingsRect = ShabaoUiStyle.drawGhostSprite(ctx,
                sx + sw - 41, panelY + 5, 18,
                ShabaoUiStyle.ICON_SETTINGS,
                th.textDim(), th.accent(), th, mx, my);
        clickZones.add(new ShabaoUiStyle.ActionZone(settingsRect, () -> {
            if (this.client != null) {
                this.client.setScreen(ShabaoConfigScreen.create(this));
            }
        }, "打开模组配置（模型 / 皮肤 / 语音）"));

        // 选中同伴槽（点击可从 MCP 检查页回到对话流）
        int slotY = panelY + ShabaoUiStyle.HEADER_H + 1;
        int slotH = 38;
        ctx.fill(sx, slotY, sx + sw, slotY + slotH, showingMcpPanel ? th.hoverWash() : th.active());
        clickZones.add(new ShabaoUiStyle.ActionZone(
                new ShabaoUiStyle.Rect(sx, slotY, sw, slotH),
                () -> showingMcpPanel = false));

        ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), sx + 8, slotY + 7, 24);

        int titleCol = showingMcpPanel ? th.text() : th.onActive();
        int metaCol = showingMcpPanel ? th.textDim() : 0xDDF0F8FF;
        int subCol = showingMcpPanel ? th.textDim() : 0xFFF2F9FF;

        String lastTime = bubbles.isEmpty() ? "" : bubbles.get(bubbles.size() - 1).time();
        int nameX = sx + 37;
        int timeW = this.textRenderer.getWidth(lastTime);
        int nameMaxW = Math.max(20, sw - 44 - timeW);
        ctx.drawText(this.textRenderer, ellipsize(companionName, nameMaxW), nameX, slotY + 7, titleCol, false);
        if (!lastTime.isEmpty()) {
            ctx.drawText(this.textRenderer, lastTime, sx + sw - timeW - 7, slotY + 7, metaCol, false);
        }

        String preview = "等待对话…";
        for (int i = bubbles.size() - 1; i >= 0; i--) {
            String txt = bubbles.get(i).text();
            if (txt != null && !txt.isBlank()) {
                preview = txt.replace('\n', ' ');
                break;
            }
        }
        ctx.drawText(this.textRenderer, ellipsize(preview, sw - 44), nameX, slotY + 20, subCol, false);

        // 状态与距离
        int y = slotY + slotH + 8;
        String phase = CompanionUiState.getLivePhase();
        int pCol = ShabaoUiStyle.phaseColor(th, phase);
        ShabaoUiStyle.drawSprite(ctx, ShabaoUiStyle.ICON_ROBOT, sx + 8, y + 1, 10, pCol);
        String pLabel = ShabaoUiStyle.phaseLabel(phase, CompanionUiState.getLiveTitle(), CompanionUiState.getLiveDurationMs());
        String distHint = findCompanionDistanceHint();
        if (!distHint.isEmpty() && ("idle".equals(phase) || phase.isBlank())) {
            pLabel = pLabel + " · " + distHint;
        }
        ctx.drawText(this.textRenderer, ellipsize(pLabel, sw - 26), sx + 22, y + 2, th.textDim(), false);
        y += 15;

        // 可点击 MCP 状态行（点开工具箱检查页）
        int mcpCount = CompanionUiState.snapshotMcpTools().size();
        boolean mcpHovered = mx >= sx && mx < sx + sw && my >= y && my < y + 16;
        if (showingMcpPanel || mcpHovered) {
            ctx.fill(sx, y, sx + sw, y + 16, showingMcpPanel ? th.active() : th.hoverWash());
        }
        int mcpIconCol = showingMcpPanel ? th.onActive() : (mcpCount > 0 ? th.accent() : th.faint());
        int mcpTxtCol = showingMcpPanel ? th.onActive() : (mcpCount > 0 ? th.accent() : th.textDim());
        ShabaoUiStyle.drawSprite(ctx, ShabaoUiStyle.ICON_PLUG, sx + 8, y + 3, 10, mcpIconCol);
        String mcpTxt = mcpCount > 0 ? ("MCP · " + mcpCount + " 工具 ▸") : "MCP · 工具列表 ▸";
        ctx.drawText(this.textRenderer, ellipsize(mcpTxt, sw - 26), sx + 22, y + 4, mcpTxtCol, false);
        clickZones.add(new ShabaoUiStyle.ActionZone(
                new ShabaoUiStyle.Rect(sx, y, sw, 16),
                () -> showingMcpPanel = !showingMcpPanel,
                "查看已挂载 MCP 工具与内置能力"));
        y += 20;

        ShabaoUiStyle.hline(ctx, sx + 8, y, sw - 16, th.divider());
        y += 8;

        ctx.drawText(this.textRenderer, "快捷指令", sx + 9, y, th.faint(), false);
        y += 12;

        for (int i = 0; i < QUICK_PROMPTS.length; i++) {
            if (y + 17 >= panelY + panelH - 4) break;
            String label = QUICK_PROMPTS[i];
            String cmd = QUICK_COMMANDS[i];
            boolean hovered = mx >= sx && mx < sx + sw && my >= y && my < y + 17;
            if (hovered) {
                ctx.fill(sx, y, sx + sw, y + 17, th.hoverWash());
            }
            ShabaoUiStyle.drawSprite(ctx, ShabaoUiStyle.ICON_MESSAGE, sx + 9, y + 3, 10,
                    hovered ? th.accent() : th.faint());
            ctx.drawText(this.textRenderer, label, sx + 23, y + 4, hovered ? th.text() : th.textDim(), false);
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    new ShabaoUiStyle.Rect(sx, y, sw, 17),
                    () -> {
                        lastSentText = cmd;
                        showingMcpPanel = false;
                        CompanionUiState.sendUserMessage(cmd);
                        stickToBottom = true;
                    }));
            y += 17;
        }
    }

    private String findCompanionDistanceHint() {
        if (this.client == null || this.client.world == null || this.client.player == null) return "";
        Box box = this.client.player.getBoundingBox().expand(96.0);
        List<CompanionEntity> list = this.client.world.getEntitiesByClass(
                CompanionEntity.class, box, e -> e != null && !e.isRemoved());
        if (list.isEmpty()) return "";
        double dist = Math.sqrt(list.get(0).squaredDistanceTo(this.client.player));
        return Math.round(dist) + "m";
    }

    private void renderMcpInspector(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my) {
        int hx = chatX + 1;
        int hw = chatW - 2;
        ctx.fill(hx, panelY + 1, hx + hw, panelY + ShabaoUiStyle.HEADER_H, th.band());
        ShabaoUiStyle.hline(ctx, hx, panelY + ShabaoUiStyle.HEADER_H, hw, th.divider());

        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostSprite(ctx, chatX + 8, panelY + 5, 18, ShabaoUiStyle.ICON_BACK,
                        th.textDim(), th.accent(), th, mx, my),
                () -> showingMcpPanel = false, "返回对话 (Esc)"));
        ctx.drawText(this.textRenderer, "MCP 工具与能力一览", chatX + 30, panelY + 10, th.text(), false);

        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostClose(ctx, chatX + chatW - 24, panelY + 5, 18,
                        th.textDim(), th.text(), th, mx, my),
                this::close, "关闭对话窗"));

        int bodyY = panelY + ShabaoUiStyle.HEADER_H + 1;
        int bodyH = panelH - ShabaoUiStyle.HEADER_H - 2;
        ctx.fill(hx, bodyY, hx + hw, bodyY + bodyH, th.band());

        ctx.enableScissor(hx, bodyY, hx + hw, bodyY + bodyH);
        int y = bodyY + 10;
        List<McpClientManager.ToolInfo> tools = CompanionUiState.snapshotMcpTools();
        List<McpClientManager.ServerStatus> statuses = CompanionUiState.snapshotMcpStatuses();
        ctx.drawText(this.textRenderer,
                "外部 MCP 工具 (" + tools.size() + ")",
                chatX + 12, y, th.accent(), false);
        y += 14;

        // 展示连接异常或已配置的 MCP 服务状态，方便直接排查端点或 Headers 问题
        for (McpClientManager.ServerStatus st : statuses) {
            if (y >= bodyY + bodyH - 42) break;
            if (st.error() != null && !st.error().isBlank()) {
                List<OrderedText> errLines = wrapText(st.error(), hw - 32);
                int cardH = 16 + Math.min(2, errLines.size()) * ShabaoUiStyle.LINE_H;
                ctx.fill(chatX + 10, y, chatX + hw - 8, y + cardH, th.thoughtWash());
                ctx.fill(chatX + 10, y, chatX + 12, y + cardH, th.danger());
                ctx.drawText(this.textRenderer,
                        ellipsize("[连接失败] " + st.name() + " (" + st.transport() + ")", hw - 32),
                        chatX + 17, y + 4, th.danger(), false);
                int ey = y + 15;
                for (int li = 0; li < Math.min(2, errLines.size()); li++) {
                    ctx.drawText(this.textRenderer, errLines.get(li), chatX + 17, ey, th.textDim(), false);
                    ey += ShabaoUiStyle.LINE_H;
                }
                y += cardH + 4;
            }
        }

        if (tools.isEmpty()) {
            for (OrderedText ot : wrapText("当前未连接外部 MCP 工具。可在右上角设置（MCP 扩展工具页）或 config/shabao-ai.json 中添加 HTTP / stdio 服务。", hw - 24)) {
                ctx.drawText(this.textRenderer, ot, chatX + 12, y, th.textDim(), false);
                y += ShabaoUiStyle.LINE_H;
            }
            y += 6;
        } else {
            for (McpClientManager.ToolInfo t : tools) {
                if (y >= bodyY + bodyH - 42) break;
                ctx.fill(chatX + 10, y, chatX + hw - 8, y + 26, th.thoughtWash());
                ctx.fill(chatX + 10, y, chatX + 12, y + 26, th.ok());
                ctx.drawText(this.textRenderer,
                        ellipsize("[" + t.serverName() + "] " + t.remoteName(), hw - 32),
                        chatX + 17, y + 4, th.text(), false);
                String desc = (t.description() == null || t.description().isBlank()) ? "外部 MCP 工具" : t.description();
                ctx.drawText(this.textRenderer, ellipsize(desc, hw - 32), chatX + 17, y + 15, th.textDim(), false);
                y += 30;
            }
        }

        ShabaoUiStyle.hline(ctx, chatX + 12, y, hw - 24, th.divider());
        y += 10;
        ctx.drawText(this.textRenderer, "内置 Agent 核心能力", chatX + 12, y, th.accent(), false);
        y += 14;
        String[] builtins = {
                "• 3D 加权 A* 寻路：开门、爬梯、游泳、过坑免费搭桥",
                "• 建筑蓝图建造：分步建造、可达性检查、急停立即回退",
                "• 自我中心感知：周围地形图、准星 look_target 识别",
                "• 对话内联：点击气泡下方过程卡可查看完整思考与工具参数"
        };
        for (String line : builtins) {
            if (y >= bodyY + bodyH - 8) break;
            for (OrderedText ot : wrapText(line, hw - 24)) {
                ctx.drawText(this.textRenderer, ot, chatX + 12, y, th.textDim(), false);
                y += ShabaoUiStyle.LINE_H;
            }
            y += 2;
        }
        ctx.disableScissor();
    }

    private void renderChatHeader(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my, String companionName) {
        int hx = chatX + 1;
        int hw = chatW - 2;
        ctx.fill(hx, panelY + 1, hx + hw, panelY + ShabaoUiStyle.HEADER_H, th.band());
        ShabaoUiStyle.hline(ctx, hx, panelY + ShabaoUiStyle.HEADER_H, hw, th.divider());

        int btnSize = 18;
        int by = panelY + 5;
        int rx = chatX + chatW - 6;

        rx -= btnSize;
        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostClose(ctx, rx, by, btnSize,
                        th.textDim(), th.text(), th, mx, my),
                this::close, "关闭对话窗 (Esc)"));
        rx -= 2;

        rx -= btnSize;
        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostSprite(ctx, rx, by, btnSize, ShabaoUiStyle.ICON_STOP,
                        th.danger(), 0xFFFF7A7A, th, mx, my),
                () -> {
                    CompanionUiState.sendUserMessage("stop");
                    stickToBottom = true;
                }, "急停当前动作 (stop)"));
        rx -= 2;

        rx -= btnSize;
        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostSprite(ctx, rx, by, btnSize, ShabaoUiStyle.ICON_DELETE,
                        th.textDim(), th.text(), th, mx, my),
                () -> CompanionUiState.sendUserMessage("清空对话"), "清空对话历史"));
        rx -= 2;

        boolean rOn = CompanionUiState.showReasoning;
        rx -= btnSize;
        clickZones.add(new ShabaoUiStyle.ActionZone(
                ShabaoUiStyle.drawGhostSprite(ctx, rx, by, btnSize, ShabaoUiStyle.ICON_CPU,
                        rOn ? th.accent() : th.faint(), th.accent(), th, mx, my),
                () -> CompanionUiState.showReasoning = !CompanionUiState.showReasoning,
                rOn ? "隐藏思考与工具过程条" : "显示思考与工具过程条"));

        ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), chatX + 9, panelY + 5, 18);
        int textLeft = chatX + 33;
        int maxTitleW = Math.max(30, rx - textLeft - 6);
        ctx.drawText(this.textRenderer, ellipsize(companionName, maxTitleW), textLeft, panelY + 5, th.text(), false);

        String phase = CompanionUiState.getLivePhase();
        String sub = ShabaoUiStyle.phaseLabel(phase, CompanionUiState.getLiveTitle(), CompanionUiState.getLiveDurationMs());
        int subColor = ("idle".equals(phase) || phase.isBlank()) ? th.accent() : ShabaoUiStyle.phaseColor(th, phase);
        ctx.drawText(this.textRenderer, ellipsize(sub, maxTitleW), textLeft, panelY + 15, subColor, false);
    }

    private void renderChatMessages(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my,
                                    String companionName, List<CompanionUiState.Bubble> bubbles) {
        ShabaoUiStyle.drawWallpaper(ctx, chatX + 1, listY, chatW - 2, listH, th);

        int contentMaxW = Math.max(96, chatW - 68);
        Identifier companionSkin = ShabaoUiStyle.companionSkin();
        Identifier playerSkin = ShabaoUiStyle.playerSkin(this.client);

        List<RenderedBlock> blocks = new ArrayList<>();
        int totalH = 8;

        String datePill = "今天 · " + companionName;
        totalH += 20;

        if (bubbles.isEmpty()) {
            totalH += 68;
        } else {
            Boolean lastVisibleFromUser = null;
            for (int i = 0; i < bubbles.size(); i++) {
                CompanionUiState.Bubble b = bubbles.get(i);

                ChipLayout chip = null;
                if (!b.fromUser() && CompanionUiState.showReasoning) {
                    List<CompanionUiState.TraceStep> traces = resolveTraces(b);
                    if (!traces.isEmpty()) {
                        chip = measureChip(b.id(), traces, Math.max(contentMaxW, chatW - 44));
                    }
                }

                boolean hasSpeech = b.text() != null && !b.text().isBlank();
                if (!hasSpeech && chip == null) {
                    continue;
                }

                boolean firstInGroup = (lastVisibleFromUser == null) || (lastVisibleFromUser != b.fromUser());
                if (lastVisibleFromUser != null) {
                    totalH += firstInGroup ? ShabaoUiStyle.BLOCK_GAP : ShabaoUiStyle.RUN_GAP;
                }
                lastVisibleFromUser = b.fromUser();

                if (chip != null) {
                    totalH += chip.totalH + (hasSpeech ? 3 : 0);
                }

                List<OrderedText> bodyLines = List.of();
                String timeStr = b.time() == null ? "" : b.time();
                boolean timeInline = false;
                int bubbleW = 0;
                int bubbleH = 0;

                if (hasSpeech) {
                    int innerMaxW = Math.max(48, contentMaxW - ShabaoUiStyle.PAD_H * 2);
                    bodyLines = wrapText(b.text(), innerMaxW);
                    if (bodyLines.isEmpty()) {
                        bodyLines = List.of(Text.literal(" ").asOrderedText());
                    }
                    int textMaxLineW = 0;
                    for (OrderedText line : bodyLines) {
                        textMaxLineW = Math.max(textMaxLineW, this.textRenderer.getWidth(line));
                    }
                    int timeW = timeStr.isEmpty() ? 0 : this.textRenderer.getWidth(timeStr);
                    int lastLineW = this.textRenderer.getWidth(bodyLines.get(bodyLines.size() - 1));
                    timeInline = !timeStr.isEmpty() && (lastLineW + 7 + timeW <= innerMaxW);

                    int bubbleInnerW = timeInline
                            ? Math.max(textMaxLineW, lastLineW + 7 + timeW)
                            : Math.max(textMaxLineW, timeW);
                    bubbleW = Math.max(36, Math.min(contentMaxW, bubbleInnerW + ShabaoUiStyle.PAD_H * 2));
                    bubbleH = ShabaoUiStyle.PAD_V * 2
                            + bodyLines.size() * ShabaoUiStyle.LINE_H
                            + (timeInline || timeStr.isEmpty() ? 0 : 9);
                    bubbleH = Math.max(ShabaoUiStyle.AV_SIZE, bubbleH);
                    totalH += bubbleH;
                }

                blocks.add(new RenderedBlock(b, firstInGroup, chip, hasSpeech, bodyLines, timeStr, timeInline, bubbleW, bubbleH));
            }
        }

        String livePhase = CompanionUiState.getLivePhase();
        List<CompanionUiState.TraceStep> liveTraces = CompanionUiState.snapshotLiveTraces();
        boolean showLive = CompanionUiState.showReasoning
                && (!liveTraces.isEmpty() || "thinking".equals(livePhase) || "streaming".equals(livePhase) || "tool".equals(livePhase));
        List<LiveRow> liveRows = new ArrayList<>();
        int liveH = 0;
        if (showLive) {
            liveRows = buildLiveRows(livePhase, liveTraces, contentMaxW - 16);
            liveH = 14 + liveRows.size() * ShabaoUiStyle.LINE_H + 4;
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

        int pillW = this.textRenderer.getWidth(datePill) + 14;
        int pillX = chatX + (chatW - pillW) / 2;
        ctx.fill(pillX, cursorY, pillX + pillW, cursorY + 13, th.serviceBg());
        ctx.drawText(this.textRenderer, datePill, pillX + 7, cursorY + 3, th.serviceFg(), false);
        cursorY += 20;

        if (blocks.isEmpty() && !showLive) {
            int cy = listY + Math.max(20, (listH - 68) / 2);
            ShabaoUiStyle.drawSkinHead(ctx, companionSkin, chatX + chatW / 2 - 12, cy, 24);
            String hi = "和 " + companionName + " 聊聊";
            ctx.drawText(this.textRenderer, hi, chatX + (chatW - this.textRenderer.getWidth(hi)) / 2,
                    cy + 30, th.text(), false);
            String tip = "T 聊天框 · H 快捷条 · G 面板 · V 语音";
            ctx.drawText(this.textRenderer, tip, chatX + (chatW - this.textRenderer.getWidth(tip)) / 2,
                    cy + 42, th.textDim(), false);
            if (!CompanionUiState.isLlmConfigured()) {
                String warnTxt = "⚙ 尚未配置模型/密钥，点此前往设置";
                int bw = Math.min(chatW - 24, this.textRenderer.getWidth(warnTxt) + 14);
                int bx = chatX + (chatW - bw) / 2;
                int by = cy + 56;
                ShabaoUiStyle.Rect cfgPill = ShabaoUiStyle.drawSoftPill(ctx, this.textRenderer, bx, by, bw, 16,
                        ellipsize(warnTxt, bw - 8), mx, my,
                        th.dark() ? 0x35D08C1E : 0x24D08C1E,
                        th.dark() ? 0x55D08C1E : 0x40D08C1E,
                        th.warn());
                clickZones.add(new ShabaoUiStyle.ActionZone(cfgPill, () -> {
                    if (this.client != null) this.client.setScreen(ShabaoConfigScreen.create(this));
                }));
            }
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

                    if (blk.chip != null) {
                        int chipY = cursorY;
                        renderChip(ctx, th, mx, my, bubX, chipY, b.id(), blk.chip);
                        cursorY += blk.chip.totalH + (blk.hasSpeech ? 3 : 0);
                    }

                    if (blk.hasSpeech) {
                        if (blk.firstInGroup) {
                            ShabaoUiStyle.drawSkinHead(ctx, companionSkin,
                                    avX, cursorY + blk.bubbleH - ShabaoUiStyle.AV_SIZE,
                                    ShabaoUiStyle.AV_SIZE);
                        }

                        ctx.fill(bubX, cursorY, bubX + blk.bubbleW, cursorY + blk.bubbleH, th.aiFill());
                        if (blk.firstInGroup) {
                            ShabaoUiStyle.drawBubbleTail(ctx, bubX, cursorY + blk.bubbleH, false, th.aiFill());
                        }

                        int ty = cursorY + ShabaoUiStyle.PAD_V;
                        for (OrderedText line : blk.bodyLines) {
                            ctx.drawText(this.textRenderer, line, bubX + ShabaoUiStyle.PAD_H, ty, th.text(), false);
                            ty += ShabaoUiStyle.LINE_H;
                        }
                        if (!blk.time.isEmpty()) {
                            int tw = this.textRenderer.getWidth(blk.time);
                            int timeX = bubX + blk.bubbleW - ShabaoUiStyle.PAD_H - tw;
                            int timeY = blk.timeInline
                                    ? cursorY + ShabaoUiStyle.PAD_V + (blk.bodyLines.size() - 1) * ShabaoUiStyle.LINE_H
                                    : cursorY + blk.bubbleH - ShabaoUiStyle.PAD_V - 8;
                            ctx.drawText(this.textRenderer, blk.time, timeX, timeY, th.inMeta(), false);
                        }

                        // 悬停气泡时右侧显示轻量复制图标
                        if (mx >= bubX && mx < bubX + blk.bubbleW + 18 && my >= cursorY && my < cursorY + blk.bubbleH
                                && my >= listY && my < listBottom) {
                            clickZones.add(new ShabaoUiStyle.ActionZone(
                                    ShabaoUiStyle.drawGhostSprite(ctx, bubX + blk.bubbleW + 3, cursorY + 2, 14,
                                            ShabaoUiStyle.ICON_COPY, th.faint(), th.accent(), th, mx, my),
                                    () -> copyText(b.text()), "复制内容"));
                        }

                        cursorY += blk.bubbleH;
                    }
                } else {
                    int avX = chatX + chatW - 10 - ShabaoUiStyle.AV_SIZE;
                    int bubX = avX - ShabaoUiStyle.AV_GAP - blk.bubbleW;

                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawSkinHead(ctx, playerSkin,
                                avX, cursorY + blk.bubbleH - ShabaoUiStyle.AV_SIZE,
                                ShabaoUiStyle.AV_SIZE);
                    }

                    ctx.fill(bubX, cursorY, bubX + blk.bubbleW, cursorY + blk.bubbleH, th.ownFill());
                    if (blk.firstInGroup) {
                        ShabaoUiStyle.drawBubbleTail(ctx, bubX + blk.bubbleW, cursorY + blk.bubbleH, true, th.ownFill());
                    }

                    int ty = cursorY + ShabaoUiStyle.PAD_V;
                    for (OrderedText line : blk.bodyLines) {
                        ctx.drawText(this.textRenderer, line, bubX + ShabaoUiStyle.PAD_H, ty, th.text(), false);
                        ty += ShabaoUiStyle.LINE_H;
                    }
                    if (!blk.time.isEmpty()) {
                        int tw = this.textRenderer.getWidth(blk.time);
                        int timeX = bubX + blk.bubbleW - ShabaoUiStyle.PAD_H - tw;
                        int timeY = blk.timeInline
                                ? cursorY + ShabaoUiStyle.PAD_V + (blk.bodyLines.size() - 1) * ShabaoUiStyle.LINE_H
                                : cursorY + blk.bubbleH - ShabaoUiStyle.PAD_V - 8;
                        ctx.drawText(this.textRenderer, blk.time, timeX, timeY, th.outMeta(), false);
                    }

                    if (mx >= bubX - 18 && mx < bubX + blk.bubbleW && my >= cursorY && my < cursorY + blk.bubbleH
                            && my >= listY && my < listBottom) {
                        clickZones.add(new ShabaoUiStyle.ActionZone(
                                ShabaoUiStyle.drawGhostSprite(ctx, bubX - 17, cursorY + 2, 14,
                                        ShabaoUiStyle.ICON_COPY, th.faint(), th.accent(), th, mx, my),
                                () -> copyText(b.text()), "复制内容"));
                    }

                    cursorY += blk.bubbleH;
                }
            }
        }

        if (showLive) {
            cursorY += ShabaoUiStyle.BLOCK_GAP;
            int lx = chatX + 8 + ShabaoUiStyle.AV_SIZE + ShabaoUiStyle.AV_GAP;
            int lw = Math.min(contentMaxW, chatW - 44);
            int barCol = ShabaoUiStyle.phaseColor(th, livePhase);
            ctx.fill(lx, cursorY, lx + lw, cursorY + liveH, th.thoughtWash());
            ctx.fill(lx, cursorY, lx + ShabaoUiStyle.TRACE_BAR_W, cursorY + liveH, barCol);

            int spinIdx = (int) ((System.currentTimeMillis() / 140L) % SPIN.length);
            String head = SPIN[spinIdx] + " " + ShabaoUiStyle.phaseLabel(
                    livePhase, CompanionUiState.getLiveTitle(), CompanionUiState.getLiveDurationMs());
            ctx.drawText(this.textRenderer, ellipsize(head, lw - 12), lx + 6, cursorY + 3, barCol, false);
            int ly = cursorY + 14;
            for (LiveRow row : liveRows) {
                ctx.drawText(this.textRenderer, row.text, lx + 6, ly, row.color, false);
                ly += ShabaoUiStyle.LINE_H;
            }
        }

        ctx.disableScissor();

        // 复制成功轻提示胶囊
        if (System.currentTimeMillis() < copyToastUntilMs) {
            String msg = "已复制到剪贴板";
            int tw = this.textRenderer.getWidth(msg) + 14;
            int tx = chatX + (chatW - tw) / 2;
            int ty = listBottom - 18;
            ctx.fill(tx, ty, tx + tw, ty + 13, th.serviceBg());
            ctx.drawText(this.textRenderer, msg, tx + 7, ty + 3, th.serviceFg(), false);
        }

        // 回到底部 ↓ 浮动按钮
        if (!stickToBottom && maxScrollPx - scrollPx > 24) {
            int jx = chatX + chatW - 24;
            int jy = listBottom - 22;
            ShabaoUiStyle.box(ctx, jx, jy, 18, 18, th.band(), th.outerBorder());
            boolean jh = mx >= jx && mx < jx + 18 && my >= jy && my < jy + 18;
            if (jh) ctx.fill(jx + 1, jy + 1, jx + 17, jy + 17, th.hoverWash());
            ShabaoUiStyle.drawSprite(ctx, ShabaoUiStyle.ICON_CHEVRON_DOWN, jx + 3, jy + 3, 12,
                    jh ? th.accent() : th.textDim());
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    new ShabaoUiStyle.Rect(jx, jy, 18, 18),
                    () -> {
                        stickToBottom = true;
                        scrollPx = maxScrollPx;
                    }, "回到底部"));
        }

        if (maxScrollPx > 0) {
            int trackH = Math.max(16, listH - 6);
            int thumbH = Math.max(14, (int) ((float) listH / Math.max(listH, totalH) * trackH));
            int thumbY = listY + 3 + (int) ((float) scrollPx / maxScrollPx * (trackH - thumbH));
            ctx.fill(chatX + chatW - 4, thumbY, chatX + chatW - 2, thumbY + thumbH,
                    (th.dark() ? 0x60FFFFFF : 0x50000000));
        }
    }

    private void copyText(String text) {
        if (this.client != null && text != null) {
            this.client.keyboard.setClipboard(text);
            copyToastUntilMs = System.currentTimeMillis() + 1400L;
        }
    }

    private List<CompanionUiState.TraceStep> resolveTraces(CompanionUiState.Bubble b) {
        if (b.traces() != null && !b.traces().isEmpty()) {
            return b.traces();
        }
        if (b.reasoning() != null && !b.reasoning().isBlank()) {
            return List.of(new CompanionUiState.TraceStep("thought", "思考", b.reasoning(), "ok", 0));
        }
        return List.of();
    }

    private ChipLayout measureChip(int bubbleId, List<CompanionUiState.TraceStep> traces, int maxW) {
        boolean expanded = CompanionUiState.isTraceExpanded(bubbleId);
        int thoughtCount = 0;
        int toolCount = 0;
        boolean hasError = false;
        String singleToolName = "";
        int singleToolMs = 0;
        for (CompanionUiState.TraceStep s : traces) {
            if ("thought".equals(s.kind())) thoughtCount++;
            else {
                toolCount++;
                singleToolName = s.title();
                singleToolMs = s.durationMs();
            }
            if ("err".equals(s.status())) hasError = true;
        }
        String summary;
        if (toolCount == 0) {
            summary = "思考过程 (" + traces.get(0).detail().length() + "字)";
        } else if (toolCount == 1 && thoughtCount == 0) {
            summary = singleToolName + (singleToolMs > 0 ? " (" + singleToolMs + "ms)" : "");
        } else if (toolCount == 1) {
            summary = "思考 · " + singleToolName + (singleToolMs > 0 ? " (" + singleToolMs + "ms)" : "");
        } else if (thoughtCount > 0) {
            summary = "思考 · 调用 " + toolCount + " 个工具";
        } else {
            summary = "调用 " + toolCount + " 个工具";
        }
        String arrow = expanded ? "▾" : "▸";
        int headerW = Math.min(maxW, Math.max(108, 22 + this.textRenderer.getWidth(summary) + 18));

        if (!expanded) {
            return new ChipLayout(summary, arrow, toolCount > 0, hasError, headerW, 15, List.of());
        }

        int bodyMaxW = maxW;
        List<ChipDetailLine> lines = new ArrayList<>();
        for (int idx = 0; idx < traces.size(); idx++) {
            CompanionUiState.TraceStep s = traces.get(idx);
            if ("thought".equals(s.kind())) {
                lines.add(new ChipDetailLine(Text.literal("思考 · " + s.title()).asOrderedText(), "thought_head"));
                for (OrderedText ot : wrapText(s.detail(), bodyMaxW - 14)) {
                    lines.add(new ChipDetailLine(ot, "thought_body"));
                }
            } else {
                String prefix = "err".equals(s.status()) ? "✗ " : "running".equals(s.status()) ? "⟳ " : "✓ ";
                String head = prefix + s.title() + (s.durationMs() > 0 ? " (" + s.durationMs() + "ms)" : "");
                String kind = "err".equals(s.status()) ? "tool_err" : "tool_ok";
                lines.add(new ChipDetailLine(Text.literal(ellipsize(head, bodyMaxW - 14)).asOrderedText(), kind));
                if (s.detail() != null && !s.detail().isBlank()) {
                    for (OrderedText ot : wrapText(s.detail(), bodyMaxW - 20)) {
                        lines.add(new ChipDetailLine(ot, "detail"));
                    }
                }
            }
        }
        int totalH = 19 + lines.size() * ShabaoUiStyle.LINE_H + 5;
        return new ChipLayout(summary, arrow, toolCount > 0, hasError, bodyMaxW, totalH, lines);
    }

    private void renderChip(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my,
                            int x, int y, int bubbleId, ChipLayout chip) {
        int h = chip.totalH;
        int w = chip.width;
        boolean hoveredHeader = mx >= x && mx < x + w && my >= y && my < y + 15
                && my >= listY && my < listBottom;

        ctx.fill(x, y, x + w, y + h, th.thoughtWash());
        if (hoveredHeader) {
            ctx.fill(x, y, x + w, y + 15, th.hoverWash());
        }
        int barCol = chip.hasError ? th.danger() : (chip.hasTool ? th.ok() : th.thoughtBar());
        ctx.fill(x, y, x + ShabaoUiStyle.TRACE_BAR_W, y + h, barCol);

        ShabaoUiStyle.drawSprite(ctx,
                chip.hasTool ? ShabaoUiStyle.ICON_PLUG : ShabaoUiStyle.ICON_CPU,
                x + 6, y + 2, 10, barCol);
        String clipped = ellipsize(chip.summary, w - 34);
        ctx.drawText(this.textRenderer, clipped, x + 20, y + 3,
                chip.hasError ? th.danger() : th.textDim(), false);
        ctx.drawText(this.textRenderer, chip.arrow, x + w - 11, y + 3, th.faint(), false);

        if (my >= listY && my < listBottom) {
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    new ShabaoUiStyle.Rect(x, y, w, 15),
                    () -> CompanionUiState.toggleTraceExpanded(bubbleId),
                    chip.lines.isEmpty() ? "点击展开思考与工具详情" : "点击折叠过程详情"));
        }

        if (!chip.lines.isEmpty()) {
            ShabaoUiStyle.hline(ctx, x + 4, y + 15, w - 8, th.divider());
            int ly = y + 19;
            for (ChipDetailLine line : chip.lines) {
                int col = switch (line.role) {
                    case "thought_head" -> th.thoughtBar();
                    case "thought_body" -> th.text();
                    case "tool_ok" -> th.ok();
                    case "tool_err" -> th.danger();
                    case "detail" -> th.textDim();
                    default -> th.textDim();
                };
                int indent = "detail".equals(line.role) ? 14 : 8;
                ctx.drawText(this.textRenderer, line.text, x + indent, ly, col, false);
                ly += ShabaoUiStyle.LINE_H;
            }
        }
    }

    private List<LiveRow> buildLiveRows(String livePhase, List<CompanionUiState.TraceStep> traces, int maxW) {
        ShabaoUiStyle.Theme th = ShabaoUiStyle.theme();
        List<LiveRow> rows = new ArrayList<>();
        int start = Math.max(0, traces.size() - 4);
        int spinIdx = (int) ((System.currentTimeMillis() / 140L) % SPIN.length);
        for (int i = start; i < traces.size(); i++) {
            CompanionUiState.TraceStep s = traces.get(i);
            String prefix = "thought".equals(s.kind()) ? "💭 "
                    : "running".equals(s.status()) ? (SPIN[spinIdx] + " ")
                    : "err".equals(s.status()) ? "✗ " : "✓ ";
            int col = "thought".equals(s.kind()) ? th.thoughtBar()
                    : "running".equals(s.status()) ? th.warn()
                    : "err".equals(s.status()) ? th.danger() : th.ok();
            String label = prefix + s.title() + (s.durationMs() > 0 ? " (" + s.durationMs() + "ms)" : "");
            rows.add(new LiveRow(Text.literal(ellipsize(label, maxW)).asOrderedText(), col));
        }
        String preview = CompanionUiState.getLivePreview();
        if (preview != null && !preview.isBlank()) {
            for (OrderedText ot : wrapText(preview, maxW)) {
                rows.add(new LiveRow(ot, th.textDim()));
            }
        }
        return rows;
    }

    private void renderConfirmStrip(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my, int y) {
        int x = chatX + 1;
        int w = chatW - 2;
        int h = 35;
        ctx.fill(x, y, x + w, y + h, th.band());
        ShabaoUiStyle.hline(ctx, x, y, w, th.divider());
        ctx.fill(x, y + 1, x + 2, y + h, th.warn());

        int btnY = y + 9;
        ShabaoUiStyle.Rect noRect = ShabaoUiStyle.drawSoftPill(ctx, this.textRenderer, x + w - 42, btnY, 34, 16,
                "N 拒绝", mx, my,
                th.dark() ? 0x35EC5353 : 0x20D64545,
                th.dark() ? 0x60EC5353 : 0x38D64545,
                th.danger());
        ShabaoUiStyle.Rect yesRect = ShabaoUiStyle.drawSoftPill(ctx, this.textRenderer, x + w - 80, btnY, 34, 16,
                "Y 同意", mx, my,
                th.dark() ? 0x3557AB5A : 0x203E9C45,
                th.dark() ? 0x6057AB5A : 0x383E9C45,
                th.ok());
        clickZones.add(new ShabaoUiStyle.ActionZone(yesRect, () -> CompanionUiState.sendConfirm(true)));
        clickZones.add(new ShabaoUiStyle.ActionZone(noRect, () -> CompanionUiState.sendConfirm(false)));

        int maxTextW = Math.max(40, w - 96);
        ctx.drawText(this.textRenderer, ellipsize(CompanionUiState.getConfirmTitle(), maxTextW),
                x + 8, y + 5, th.warn(), false);
        ctx.drawText(this.textRenderer, ellipsize(CompanionUiState.getConfirmPrompt(), maxTextW),
                x + 8, y + 17, th.text(), false);

        float prog = CompanionUiState.getConfirmProgress();
        int barW = Math.max(0, Math.round(w * prog));
        if (barW > 0) {
            ctx.fill(x, y + h - 1, x + barW, y + h, th.warn());
        }
    }

    private void renderComposer(DrawContext ctx, ShabaoUiStyle.Theme th, int mx, int my) {
        int bx = chatX + 1;
        int bw = chatW - 2;
        ctx.fill(bx, composerY, bx + bw, panelY + panelH - 1, th.band());
        ShabaoUiStyle.hline(ctx, bx, composerY, bw, th.divider());

        boolean hasText = input != null && !input.getText().isBlank();
        if (input == null || input.getText().isEmpty()) {
            ctx.drawText(this.textRenderer, "写一条消息…", inputX, inputY, th.faint(), false);
        }

        String phase = CompanionUiState.getLivePhase();
        boolean busy = phase != null && !phase.isBlank() && !"idle".equals(phase);
        int sendX = chatX + chatW - 24;
        int sendY = composerY + 3;
        if (!hasText && busy) {
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    ShabaoUiStyle.drawGhostSprite(ctx, sendX, sendY, 18, ShabaoUiStyle.ICON_STOP,
                            th.danger(), 0xFFFF7A7A, th, mx, my),
                    () -> {
                        CompanionUiState.sendUserMessage("stop");
                        stickToBottom = true;
                    }, "急停"));
        } else {
            clickZones.add(new ShabaoUiStyle.ActionZone(
                    ShabaoUiStyle.drawGhostSprite(ctx, sendX, sendY, 18, ShabaoUiStyle.ICON_SEND,
                            hasText ? th.cta() : th.faint(), th.accent(), th, mx, my),
                    this::sendCurrentInput, "发送消息 (Enter)"));
        }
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
        if (text == null || maxW <= 8) return "";
        if (this.textRenderer.getWidth(text) <= maxW) return text;
        return this.textRenderer.trimToWidth(text, Math.max(4, maxW - this.textRenderer.getWidth("…"))) + "…";
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private record ChipDetailLine(OrderedText text, String role) {}

    private record ChipLayout(String summary, String arrow, boolean hasTool, boolean hasError,
                              int width, int totalH, List<ChipDetailLine> lines) {}

    private record LiveRow(OrderedText text, int color) {}

    private record RenderedBlock(
            CompanionUiState.Bubble bubble,
            boolean firstInGroup,
            ChipLayout chip,
            boolean hasSpeech,
            List<OrderedText> bodyLines,
            String time,
            boolean timeInline,
            int bubbleW,
            int bubbleH) {}
}
