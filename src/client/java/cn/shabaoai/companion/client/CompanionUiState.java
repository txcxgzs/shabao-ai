/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.client;

import cn.shabaoai.companion.ai.mcp.McpClientManager;
import cn.shabaoai.companion.net.AiConfirmPayload;
import cn.shabaoai.companion.net.AiPromptPayload;
import cn.shabaoai.companion.net.CompanionUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 客户端对话与实时过程追踪容器：
 * 驱动独立对话窗、可折叠思考/工具调用过程条、HUD 状态胶囊与确认卡片。
 */
public final class CompanionUiState {

    /** 单个过程步（thought = 思考，tool = 工具/动作调用；status = running / ok / err）。 */
    public record TraceStep(String kind, String title, String detail, String status, int durationMs) {}

    public record Bubble(int id, boolean fromUser, String sender, String text,
                         String reasoning, List<TraceStep> traces, String time) {}

    private static final int MAX_BUBBLES = 80;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static int nextBubbleId = 1;
    private static final List<Bubble> BUBBLES = new ArrayList<>();
    private static final List<TraceStep> IN_FLIGHT_TRACES = new ArrayList<>();
    private static final Set<Integer> EXPANDED_TRACE_IDS = new HashSet<>();
    private static final List<McpClientManager.ToolInfo> SYNCED_MCP_TOOLS = new ArrayList<>();
    private static final List<McpClientManager.ServerStatus> SYNCED_MCP_STATUSES = new ArrayList<>();
    private static volatile boolean mcpMetaSynced = false;
    private static volatile boolean llmConfigured = true;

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
                if (!IN_FLIGHT_TRACES.isEmpty()) {
                    // 若上一轮中途急停/静默收尾未吐出 assistant_msg，在下一轮开始前收口其过程条
                    appendBubble(new Bubble(nextBubbleId++, false, "", "", lastReasoning,
                            List.copyOf(IN_FLIGHT_TRACES), now));
                    IN_FLIGHT_TRACES.clear();
                    lastReasoning = "";
                }
                String t = p.text() == null ? "" : p.text().trim();
                if (!t.isEmpty()) {
                    appendBubble(new Bubble(nextBubbleId++, true, p.title(), t, "", List.of(), now));
                }
            }
            case "assistant_msg" -> {
                String t = p.text() == null ? "" : p.text().trim();
                if (!t.isEmpty()) {
                    List<TraceStep> traces = IN_FLIGHT_TRACES.isEmpty()
                            ? List.of() : List.copyOf(IN_FLIGHT_TRACES);
                    appendBubble(new Bubble(nextBubbleId++, false, p.title(), t, lastReasoning, traces, now));
                    IN_FLIGHT_TRACES.clear();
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
            case "reasoning_full" -> {
                String txt = p.text() == null ? "" : p.text().trim();
                if (!txt.isEmpty()) {
                    String title = p.title() == null || p.title().isBlank() ? "思考" : p.title();
                    boolean dup = !IN_FLIGHT_TRACES.isEmpty()
                            && "thought".equals(IN_FLIGHT_TRACES.get(IN_FLIGHT_TRACES.size() - 1).kind())
                            && txt.equals(IN_FLIGHT_TRACES.get(IN_FLIGHT_TRACES.size() - 1).detail());
                    if (!dup) {
                        IN_FLIGHT_TRACES.add(new TraceStep("thought", title, txt, "ok", p.durationMs()));
                        lastReasoning = lastReasoning.isEmpty() ? txt : (lastReasoning + "\n\n" + txt);
                    }
                }
            }
            case "tool_start" -> {
                String label = p.title() == null || p.title().isBlank() ? "执行动作" : p.title();
                String args = p.text() == null ? "" : p.text().trim();
                IN_FLIGHT_TRACES.add(new TraceStep("tool", label, args, "running", 0));
                livePhase = "tool";
                liveTitle = label;
                livePreview = args;
                liveDurationMs = 0;
            }
            case "tool_end" -> {
                String rawTitle = p.title() == null ? "" : p.title();
                String st = rawTitle.startsWith("err:") ? "err" : "ok";
                String label = rawTitle.startsWith("ok:") || rawTitle.startsWith("err:")
                        ? rawTitle.substring(rawTitle.indexOf(':') + 1)
                        : (rawTitle.isBlank() ? "执行动作" : rawTitle);
                String result = p.text() == null ? "" : p.text().trim();
                int matchIdx = -1;
                for (int i = IN_FLIGHT_TRACES.size() - 1; i >= 0; i--) {
                    TraceStep s = IN_FLIGHT_TRACES.get(i);
                    if ("tool".equals(s.kind()) && "running".equals(s.status()) && s.title().equals(label)) {
                        matchIdx = i;
                        break;
                    }
                }
                if (matchIdx >= 0) {
                    TraceStep prev = IN_FLIGHT_TRACES.get(matchIdx);
                    String combined = combineArgsAndResult(prev.detail(), result);
                    IN_FLIGHT_TRACES.set(matchIdx, new TraceStep("tool", label, combined, st, p.durationMs()));
                } else {
                    IN_FLIGHT_TRACES.add(new TraceStep("tool", label, result, st, p.durationMs()));
                }
            }
            case "status" -> {
                String nextPhase = p.text() == null ? "" : p.text();
                livePhase = nextPhase;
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
            case "mcp_meta" -> applyMcpMeta(p.title(), p.text());
            case "clear_history" -> {
                BUBBLES.clear();
                IN_FLIGHT_TRACES.clear();
                EXPANDED_TRACE_IDS.clear();
                lastReasoning = "";
                livePhase = "";
                livePreview = "";
            }
            default -> {}
        }
    }

    public static synchronized void resetAll() {
        BUBBLES.clear();
        IN_FLIGHT_TRACES.clear();
        EXPANDED_TRACE_IDS.clear();
        SYNCED_MCP_TOOLS.clear();
        SYNCED_MCP_STATUSES.clear();
        mcpMetaSynced = false;
        llmConfigured = true;
        lastReasoning = "";
        livePhase = "";
        liveTitle = "";
        livePreview = "";
        liveDurationMs = 0;
        clearConfirm();
    }

    private static void applyMcpMeta(String title, String body) {
        mcpMetaSynced = true;
        llmConfigured = !"unconfigured".equals(title);
        SYNCED_MCP_TOOLS.clear();
        SYNCED_MCP_STATUSES.clear();
        if (body == null || body.isBlank()) return;
        for (String line : body.split("\\r?\\n")) {
            if (line.isBlank()) continue;
            if (line.startsWith("#STATUS\t")) {
                String[] sp = line.split("\t", 6);
                String name = sp.length > 1 ? sp[1] : "mcp";
                String transport = sp.length > 2 ? sp[2] : "http";
                boolean enabled = sp.length > 3 && Boolean.parseBoolean(sp[3]);
                int count = 0;
                if (sp.length > 4) {
                    try { count = Integer.parseInt(sp[4]); } catch (NumberFormatException ignored) {}
                }
                String err = sp.length > 5 ? sp[5] : "";
                SYNCED_MCP_STATUSES.add(new McpClientManager.ServerStatus(name, transport, enabled, count, err));
                continue;
            }
            String[] parts = line.split("\t", 4);
            String srv = parts.length > 0 ? parts[0] : "mcp";
            String remote = parts.length > 1 ? parts[1] : "";
            String exposed = parts.length > 2 ? parts[2] : remote;
            String desc = parts.length > 3 ? parts[3] : "";
            SYNCED_MCP_TOOLS.add(new McpClientManager.ToolInfo(srv, remote, exposed, desc));
        }
    }

    public static synchronized List<McpClientManager.ToolInfo> snapshotMcpTools() {
        if (mcpMetaSynced) {
            return Collections.unmodifiableList(new ArrayList<>(SYNCED_MCP_TOOLS));
        }
        return McpClientManager.get().snapshotTools();
    }

    public static synchronized List<McpClientManager.ServerStatus> snapshotMcpStatuses() {
        if (mcpMetaSynced) {
            return Collections.unmodifiableList(new ArrayList<>(SYNCED_MCP_STATUSES));
        }
        return McpClientManager.get().snapshotStatuses();
    }

    public static boolean isLlmConfigured() {
        return llmConfigured;
    }

    public static void setClientLlmConfigured(boolean configured) {
        llmConfigured = configured;
    }

    private static String combineArgsAndResult(String args, String result) {
        boolean hasArgs = args != null && !args.isBlank();
        boolean hasRes = result != null && !result.isBlank();
        if (hasArgs && hasRes) return "入参: " + args + "\n结果: " + result;
        if (hasRes) return "结果: " + result;
        if (hasArgs) return "入参: " + args;
        return "";
    }

    private static void appendBubble(Bubble b) {
        if (!BUBBLES.isEmpty()) {
            Bubble last = BUBBLES.get(BUBBLES.size() - 1);
            if (last.fromUser() == b.fromUser() && last.text().equals(b.text()) && b.fromUser()) {
                return;
            }
        }
        BUBBLES.add(b);
        while (BUBBLES.size() > MAX_BUBBLES) {
            Bubble evicted = BUBBLES.remove(0);
            EXPANDED_TRACE_IDS.remove(evicted.id());
        }
    }

    public static synchronized List<Bubble> snapshotBubbles() {
        return Collections.unmodifiableList(new ArrayList<>(BUBBLES));
    }

    public static synchronized List<TraceStep> snapshotLiveTraces() {
        return Collections.unmodifiableList(new ArrayList<>(IN_FLIGHT_TRACES));
    }

    public static synchronized boolean isTraceExpanded(int bubbleId) {
        return EXPANDED_TRACE_IDS.contains(bubbleId);
    }

    public static synchronized void toggleTraceExpanded(int bubbleId) {
        if (!EXPANDED_TRACE_IDS.add(bubbleId)) {
            EXPANDED_TRACE_IDS.remove(bubbleId);
        }
    }

    public static void sendUserMessage(String text) {
        if (text == null || text.isBlank()) return;
        String trimmed = text.trim();
        if (ClientPlayNetworking.canSend(AiPromptPayload.ID)) {
            ClientPlayNetworking.send(new AiPromptPayload(trimmed));
        }
    }

    public static void sendConfirm(boolean approved) {
        if (!hasPendingConfirm()) return;
        if (ClientPlayNetworking.canSend(AiConfirmPayload.ID)) {
            ClientPlayNetworking.send(new AiConfirmPayload(approved));
        }
        clearConfirm();
    }

    public static void clearConfirm() {
        confirmPrompt = null;
        confirmDeadlineMs = 0;
    }

    public static boolean hasPendingConfirm() {
        if (confirmPrompt == null) return false;
        if (System.currentTimeMillis() > confirmDeadlineMs) {
            clearConfirm();
            return false;
        }
        return true;
    }

    public static String getConfirmTitle() { return confirmTitle; }
    public static String getConfirmPrompt() { return confirmPrompt == null ? "" : confirmPrompt; }

    public static float getConfirmProgress() {
        long total = Math.max(1L, confirmDeadlineMs - confirmStartMs);
        long rem = Math.max(0L, confirmDeadlineMs - System.currentTimeMillis());
        return Math.min(1.0F, (float) rem / (float) total);
    }

    public static String getLivePhase() { return livePhase; }
    public static String getLiveTitle() { return liveTitle; }
    public static String getLivePreview() { return livePreview; }
    public static int getLiveDurationMs() { return liveDurationMs; }
}
