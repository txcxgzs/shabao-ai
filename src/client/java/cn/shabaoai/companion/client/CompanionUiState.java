/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.client;

import cn.shabaoai.companion.net.AiConfirmPayload;
import cn.shabaoai.companion.net.AiPromptPayload;
import cn.shabaoai.companion.net.CompanionUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 客户端对话与实时状态容器：驱动独立对话窗、HUD 状态胶囊与确认卡片。
 */
public final class CompanionUiState {

    public record Bubble(boolean fromUser, String sender, String text, String reasoning, String time) {}

    private static final int MAX_BUBBLES = 80;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static final List<Bubble> BUBBLES = new ArrayList<>();
    private static volatile String livePhase = "";
    private static volatile String liveTitle = "";
    private static volatile String livePreview = "";
    private static volatile int liveDurationMs = 0;
    private static volatile String lastReasoning = "";

    private static volatile String confirmPrompt = null;
    private static volatile String confirmTitle = "确认";
    private static volatile long confirmStartMs = 0;
    private static volatile long confirmDeadlineMs = 0;

    public static volatile boolean showReasoning = true;

    private CompanionUiState() {}

    public static synchronized void onPayload(CompanionUiPayload p) {
        if (p == null) return;
        String now = LocalTime.now().format(TIME_FMT);
        switch (p.kind()) {
            case "user_msg" -> {
                String t = p.text() == null ? "" : p.text().trim();
                if (!t.isEmpty()) {
                    appendBubble(new Bubble(true, p.title(), t, "", now));
                }
            }
            case "assistant_msg" -> {
                String t = p.text() == null ? "" : p.text().trim();
                if (!t.isEmpty()) {
                    appendBubble(new Bubble(false, p.title(), t, lastReasoning, now));
                    lastReasoning = "";
                }
                livePhase = "";
                livePreview = "";
            }
            case "thinking" -> {
                livePhase = "thinking";
                liveTitle = p.title();
                livePreview = p.text();
                liveDurationMs = p.durationMs();
            }
            case "streaming" -> {
                livePhase = "streaming";
                liveTitle = p.title();
                livePreview = p.text();
                liveDurationMs = p.durationMs();
            }
            case "reasoning_full" -> lastReasoning = p.text() == null ? "" : p.text();
            case "status" -> {
                livePhase = p.text() == null ? "" : p.text();
                liveTitle = p.title();
                livePreview = "";
                liveDurationMs = p.durationMs();
            }
            case "confirm" -> {
                confirmTitle = p.title();
                confirmPrompt = p.text();
                confirmStartMs = System.currentTimeMillis();
                confirmDeadlineMs = confirmStartMs + Math.max(5000, p.durationMs());
            }
            case "confirm_clear" -> clearConfirm();
            case "clear_history" -> {
                BUBBLES.clear();
                lastReasoning = "";
                livePhase = "";
                livePreview = "";
            }
            default -> {}
        }
    }

    private static void appendBubble(Bubble b) {
        // 避免客户端本地预先插入与服务端回推重复
        if (!BUBBLES.isEmpty()) {
            Bubble last = BUBBLES.get(BUBBLES.size() - 1);
            if (last.fromUser() == b.fromUser() && last.text().equals(b.text()) && b.fromUser()) {
                return;
            }
        }
        BUBBLES.add(b);
        while (BUBBLES.size() > MAX_BUBBLES) {
            BUBBLES.remove(0);
        }
    }

    public static synchronized List<Bubble> snapshotBubbles() {
        return Collections.unmodifiableList(new ArrayList<>(BUBBLES));
    }

    public static void sendUserMessage(String text) {
        String s = text == null ? "" : text.trim();
        if (s.isEmpty()) return;
        if (ClientPlayNetworking.canSend(AiPromptPayload.ID)) {
            ClientPlayNetworking.send(new AiPromptPayload(s));
        }
    }

    public static void sendConfirm(boolean approved) {
        clearConfirm();
        if (ClientPlayNetworking.canSend(AiConfirmPayload.ID)) {
            ClientPlayNetworking.send(new AiConfirmPayload(approved));
        }
    }

    public static void clearConfirm() {
        confirmPrompt = null;
        confirmDeadlineMs = 0;
    }

    public static boolean hasPendingConfirm() {
        if (confirmPrompt == null) return false;
        if (System.currentTimeMillis() > confirmDeadlineMs) {
            confirmPrompt = null;
            return false;
        }
        return true;
    }

    public static String getConfirmTitle() { return confirmTitle; }
    public static String getConfirmPrompt() { return confirmPrompt; }

    public static float getConfirmProgress() {
        if (!hasPendingConfirm()) return 0f;
        long total = Math.max(1, confirmDeadlineMs - confirmStartMs);
        long rem = Math.max(0, confirmDeadlineMs - System.currentTimeMillis());
        return (float) rem / (float) total;
    }

    public static String getLivePhase() { return livePhase; }
    public static String getLiveTitle() { return liveTitle; }
    public static String getLivePreview() { return livePreview; }
    public static int getLiveDurationMs() { return liveDurationMs; }
}
