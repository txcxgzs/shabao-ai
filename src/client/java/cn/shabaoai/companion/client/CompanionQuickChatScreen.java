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

import cn.shabaoai.companion.config.ModConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * 极简悬浮快捷输入条（H 键唤出）：
 * 不模糊、不压暗游戏世界画面，屏幕下方浮出单行轻卡片，回车即发即关。
 */
public final class CompanionQuickChatScreen extends Screen {

    private static final int BAR_W = 312;
    private static final int BAR_H = 24;
    private static final long OPEN_MS = 140L;

    private final long openedAtMs = System.currentTimeMillis();
    private TextFieldWidget input;
    private ShabaoUiStyle.Rect expandRect;
    private ShabaoUiStyle.Rect sendRect;

    public CompanionQuickChatScreen() {
        super(Text.literal("快捷对话"));
    }

    @Override
    protected void init() {
        super.init();
        String name = ModConfig.get().companionName;
        if (name == null || name.isBlank()) name = "沙包";
        int tagW = 14 + 4 + this.textRenderer.getWidth(name) + 8;

        int bx = (this.width - BAR_W) / 2;
        int by = this.height - 46;
        int ix = bx + 6 + tagW + 6;
        int iw = BAR_W - 6 - tagW - 6 - 42;

        String prev = input != null ? input.getText() : "";
        input = new TextFieldWidget(this.textRenderer, ix, by + 8, Math.max(40, iw), 12, Text.literal("说一句…"));
        input.setMaxLength(500);
        input.setDrawsBackground(false);
        input.setEditableColor(ShabaoUiStyle.theme().text());
        input.setText(prev);
        this.addDrawableChild(input);
        this.setInitialFocus(input);
    }

    private void submitAndClose() {
        if (input != null && !input.getText().isBlank()) {
            CompanionUiState.sendUserMessage(input.getText().trim());
        }
        this.close();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && input != null) {
            submitAndClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            if (expandRect != null && expandRect.contains(mouseX, mouseY)) {
                if (this.client != null) {
                    this.client.setScreen(new CompanionChatScreen());
                }
                return true;
            }
            if (sendRect != null && sendRect.contains(mouseX, mouseY)) {
                submitAndClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // 刻意留空：保持身后游戏世界完全清晰不模糊
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ShabaoUiStyle.Theme th = ShabaoUiStyle.theme();
        if (input != null) input.setEditableColor(th.text());

        float prog = Math.min(1.0F, (System.currentTimeMillis() - openedAtMs) / (float) OPEN_MS);
        float ease = 1.0F - (float) Math.pow(1.0F - prog, 3.0);
        int dy = Math.round(8.0F * (1.0F - ease));

        int bx = (this.width - BAR_W) / 2;
        int by = this.height - 46;

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, dy, 0);

        ShabaoUiStyle.box(ctx, bx, by, BAR_W, BAR_H, th.band(), th.outerBorder());

        String name = ModConfig.get().companionName;
        if (name == null || name.isBlank()) name = "沙包";
        ShabaoUiStyle.drawSkinHead(ctx, ShabaoUiStyle.companionSkin(), bx + 6, by + 5, 14);
        int nameX = bx + 24;
        ctx.drawText(this.textRenderer, name, nameX, by + 8, th.text(), false);

        int divX = nameX + this.textRenderer.getWidth(name) + 6;
        ShabaoUiStyle.vline(ctx, divX, by + 5, BAR_H - 10, th.divider());

        if (input == null || input.getText().isEmpty()) {
            ctx.drawText(this.textRenderer, "直接对" + name + "说点什么… (Enter 发送)",
                    divX + 6, by + 8, th.faint(), false);
        }

        expandRect = ShabaoUiStyle.drawGhostIcon(ctx, bx + BAR_W - 40, by + 3, 18,
                ShabaoUiStyle.Icon.EXPAND, th.textDim(), th.accent(), th, mouseX, mouseY);
        boolean hasText = input != null && !input.getText().isBlank();
        sendRect = ShabaoUiStyle.drawGhostIcon(ctx, bx + BAR_W - 21, by + 3, 18,
                ShabaoUiStyle.Icon.SEND, hasText ? th.accent() : th.faint(), th.accent(), th, mouseX, mouseY);

        if (input != null) {
            input.render(ctx, mouseX, mouseY, delta);
        }
        ctx.getMatrices().pop();

        if (expandRect.contains(mouseX, mouseY)) {
            ctx.drawTooltip(this.textRenderer, Text.literal("展开完整对话窗 (G)"), mouseX, mouseY);
        } else if (sendRect.contains(mouseX, mouseY)) {
            ctx.drawTooltip(this.textRenderer, Text.literal("发送并关闭 (Enter)"), mouseX, mouseY);
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
