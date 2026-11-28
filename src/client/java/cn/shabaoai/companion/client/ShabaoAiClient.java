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

import cn.shabaoai.companion.entity.ModEntities;
import cn.shabaoai.companion.net.CompanionUiPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.ScreenshotRecorder;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端初始化。
 *
 * <p>注册 {@link CompanionRenderer}：让 AI 队友实体用玩家模型渲染，
 * 这样在游戏里看起来就是一个真实的玩家。
 *
 * <p>保留 V 键语音输入功能和 TTS 播放。
 */
public final class ShabaoAiClient implements ClientModInitializer {
    private final VoiceController voice = new VoiceController();
    private boolean held;
    private boolean suppressUntilRelease;
    private boolean yHandled;
    private boolean nHandled;
    private boolean autotestScreenshotTaken;
    private long autotestScreenshotAtMs;
    private long autotestExitAtMs;

    @Override
    public void onInitializeClient() {
        // 注册队友实体渲染器：用 PlayerEntityModel 渲染，看起来像真实玩家
        EntityRendererRegistry.register(ModEntities.COMPANION, CompanionRenderer::new);
        // 注册建筑绿色预览渲染器
        BuildPreviewRenderer.register();
        // 注册 HUD 状态胶囊与快捷确认卡片
        HudRenderCallback.EVENT.register(CompanionHudOverlay::render);

        // V 键按住语音对话，G 键打开独立气泡对话窗口，H 键打开底部极简快捷输入条
        KeyBinding key = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shabao_ai.voice", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V, "category.shabao_ai"));
        KeyBinding chatKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shabao_ai.chat", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, "category.shabao_ai"));
        KeyBinding quickChatKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shabao_ai.quick_chat", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_H, "category.shabao_ai"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (chatKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    client.setScreen(new CompanionChatScreen());
                } else if (client.currentScreen instanceof CompanionChatScreen) {
                    client.setScreen(null);
                }
            }
            while (quickChatKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    client.setScreen(new CompanionQuickChatScreen());
                } else if (client.currentScreen instanceof CompanionQuickChatScreen) {
                    client.setScreen(null);
                }
            }
            if (client.currentScreen == null && client.player != null && CompanionUiState.hasPendingConfirm()) {
                long win = client.getWindow().getHandle();
                boolean yDown = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_Y) == GLFW.GLFW_PRESS;
                boolean nDown = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_N) == GLFW.GLFW_PRESS;
                if (yDown && !yHandled) {
                    CompanionUiState.sendConfirm(true);
                } else if (nDown && !nHandled) {
                    CompanionUiState.sendConfirm(false);
                }
                yHandled = yDown;
                nHandled = nDown;
            } else {
                yHandled = false;
                nHandled = false;
            }
            boolean now = key.isPressed();
            if (client.currentScreen != null) {
                if (voice.isRecording()) voice.stop(client);
                suppressUntilRelease = now;
            } else {
                if (now && !held && !suppressUntilRelease) voice.start(client);
                if (!now && held && voice.isRecording()) voice.stop(client);
                if (now && voice.hasTimedOut()) { voice.stop(client); suppressUntilRelease = true; }
            }
            if (!now) suppressUntilRelease = false;
            held = now;

            if (Boolean.getBoolean("shabaoai.autotest")) {
                handleAutotestClientTick(client);
            }
        });
        // 收到 AI 回复时播放 TTS
        ClientPlayNetworking.registerGlobalReceiver(cn.shabaoai.companion.net.AiReplyPayload.ID,
                (payload, context) -> voice.speak(context.client(), payload.text()));
        // 收到 UI 状态事件时更新客户端对话窗、HUD 胶囊与确认卡片
        ClientPlayNetworking.registerGlobalReceiver(CompanionUiPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    if ("open_quick_chat".equals(payload.kind())) {
                        if (context.client().currentScreen == null && context.client().player != null) {
                            context.client().setScreen(new CompanionQuickChatScreen());
                        }
                        return;
                    }
                    if ("open_chat".equals(payload.kind())) {
                        if (context.client().currentScreen == null && context.client().player != null) {
                            context.client().setScreen(new CompanionChatScreen());
                        }
                        return;
                    }
                    CompanionUiState.onPayload(payload);
                }));
        // 离开当前存档/服务器时清理静态对话历史，防止跨世界串台
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(CompanionUiState::resetAll));
    }

    private void handleAutotestClientTick(net.minecraft.client.MinecraftClient client) {
        Path flag = Path.of("logs", "shabao-ai-autotest-done.flag");
        long now = System.currentTimeMillis();
        if (!autotestScreenshotTaken && Files.exists(flag)) {
            if (autotestScreenshotAtMs == 0) {
                // 先打开全新气泡对话界面，等几帧渲染后再截清晰 UI 实景图
                client.setScreen(new CompanionChatScreen());
                autotestScreenshotAtMs = now + 450;
                return;
            }
            if (now >= autotestScreenshotAtMs) {
                autotestScreenshotTaken = true;
                try {
                    ScreenshotRecorder.saveScreenshot(
                            client.runDirectory,
                            "autotest-final.png",
                            client.getFramebuffer(),
                            msg -> {}
                    );
                } catch (Exception ignored) {}
                autotestExitAtMs = now + 900;
            }
        }
        if (autotestExitAtMs > 0 && now >= autotestExitAtMs) {
            autotestExitAtMs = Long.MAX_VALUE;
            client.scheduleStop();
        }
    }
}
