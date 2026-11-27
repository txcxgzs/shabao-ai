/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 出站协议视图构造器（ProtocolView）：严格分离「持久对话历史」与「瞬态运行时状态」。
 *
 * <p>核心职责：
 * <ol>
 *   <li>绝不修改调用方传入的持久历史列表，只在出站副本上整理与注入 {@code <runtime_state>}；</li>
 *   <li>修复任何悬挂的 {@code assistant.tool_calls}（自动补齐缺失的占位 {@code tool} 消息）
 *       并剔除孤立无主的 {@code tool} 消息，彻底杜绝 OpenAI/DeepSeek 400；</li>
 *   <li>压缩过早轮次里冗长的 {@code tool} 输出（保留最近 6 条完整回执，其余裁剪），防止
 *       旧地形扫描/教程原文长期挤占上下文窗口；</li>
 *   <li>合并相邻同向 {@code user} 消息，保证严格角色交替的兼容端点也能正常解析。</li>
 * </ol>
 */
public final class ProtocolView {

    private static final int KEEP_RECENT_FULL_TOOLS = 6;
    private static final int COMPACT_TOOL_MAX_CHARS = 600;
    private static final int COMPACT_HEAD_CHARS = 360;
    private static final int COMPACT_TAIL_CHARS = 160;

    private ProtocolView() {}

    /**
     * 基于持久对话历史与本轮瞬态运行时状态，构造可直接发送给 LLM 的消息视图。
     *
     * @param rawHistory       持久会话历史（只读，不会被修改）
     * @param runtimeStateText 本轮瞬态运行时状态文本（可空；仅注入出站副本，绝不进持久历史）
     * @return 修复配对、压缩陈旧工具输出、并附带瞬态状态的消息副本
     */
    public static List<JsonObject> prepareForWire(List<JsonObject> rawHistory, String runtimeStateText) {
        List<JsonObject> repaired = repairAndCopy(rawHistory);
        compactOlderTools(repaired);
        List<JsonObject> merged = mergeConsecutiveUsers(repaired);
        attachEphemeralState(merged, runtimeStateText);
        return merged;
    }

    private static List<JsonObject> repairAndCopy(List<JsonObject> rawHistory) {
        List<JsonObject> out = new ArrayList<>();
        if (rawHistory == null || rawHistory.isEmpty()) return out;

        // 先扫描并保证 assistant(tool_calls) 与其后紧跟的 tool 消息严格配对，同时剔除孤立 tool 消息
        Set<String> activePendingIds = null;
        for (int i = 0; i < rawHistory.size(); i++) {
            JsonObject src = rawHistory.get(i);
            if (src == null) continue;
            JsonObject copy = src.deepCopy();
            String role = roleOf(copy);

            if ("tool".equals(role)) {
                String callId = stringProp(copy, "tool_call_id");
                if (activePendingIds != null && callId != null && activePendingIds.remove(callId)) {
                    out.add(copy);
                    if (activePendingIds.isEmpty()) activePendingIds = null;
                }
                // 否则为孤立 tool 消息（如压缩/截断残留），直接跳过避免 400
                continue;
            }

            // 遇到非 tool 消息时，若上一条 assistant(tool_calls) 仍有未响应的 id，先补齐占位 tool
            if (activePendingIds != null && !activePendingIds.isEmpty()) {
                appendPlaceholderTools(out, activePendingIds);
                activePendingIds = null;
            }

            out.add(copy);
            if ("assistant".equals(role)) {
                Set<String> declared = extractToolCallIds(copy);
                if (!declared.isEmpty()) {
                    activePendingIds = declared;
                }
            }
        }

        if (activePendingIds != null && !activePendingIds.isEmpty()) {
            appendPlaceholderTools(out, activePendingIds);
        }
        return out;
    }

    private static void appendPlaceholderTools(List<JsonObject> out, Set<String> missingIds) {
        for (String id : missingIds) {
            JsonObject placeholder = new JsonObject();
            placeholder.addProperty("role", "tool");
            placeholder.addProperty("tool_call_id", id);
            placeholder.addProperty("content", "[工具结果] 上次动作未能执行完成（已中止或未闭合）");
            out.add(placeholder);
        }
    }

    private static void compactOlderTools(List<JsonObject> messages) {
        List<Integer> toolIndices = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            if ("tool".equals(roleOf(messages.get(i)))) {
                toolIndices.add(i);
            }
        }
        int compactLimit = toolIndices.size() - KEEP_RECENT_FULL_TOOLS;
        for (int idx = 0; idx < compactLimit; idx++) {
            JsonObject toolMsg = messages.get(toolIndices.get(idx));
            String content = stringProp(toolMsg, "content");
            if (content != null && content.length() > COMPACT_TOOL_MAX_CHARS) {
                String shortened = content.substring(0, COMPACT_HEAD_CHARS)
                        + "\n... [早期工具输出已折叠 " + (content.length() - COMPACT_HEAD_CHARS - COMPACT_TAIL_CHARS) + " 字符] ...\n"
                        + content.substring(content.length() - COMPACT_TAIL_CHARS);
                toolMsg.addProperty("content", shortened);
            }
        }
    }

    private static List<JsonObject> mergeConsecutiveUsers(List<JsonObject> messages) {
        List<JsonObject> out = new ArrayList<>(messages.size());
        for (JsonObject m : messages) {
            if (!out.isEmpty() && "user".equals(roleOf(m)) && "user".equals(roleOf(out.get(out.size() - 1)))) {
                JsonObject prev = out.get(out.size() - 1);
                String prevText = stringProp(prev, "content");
                String curText = stringProp(m, "content");
                String combined = (prevText == null || prevText.isBlank()) ? curText
                        : (curText == null || curText.isBlank()) ? prevText
                        : prevText + "\n\n" + curText;
                prev.addProperty("content", combined == null ? "" : combined);
            } else {
                out.add(m);
            }
        }
        return out;
    }

    private static void attachEphemeralState(List<JsonObject> out, String runtimeStateText) {
        if (runtimeStateText == null || runtimeStateText.isBlank()) return;
        String block = "<runtime_state>\n" + runtimeStateText.trim() + "\n</runtime_state>";
        if (!out.isEmpty() && "user".equals(roleOf(out.get(out.size() - 1)))) {
            JsonObject last = out.get(out.size() - 1);
            String cur = stringProp(last, "content");
            last.addProperty("content", (cur == null || cur.isBlank()) ? block : cur + "\n\n" + block);
        } else {
            JsonObject msg = new JsonObject();
            msg.addProperty("role", "user");
            msg.addProperty("content", block);
            out.add(msg);
        }
    }

    private static Set<String> extractToolCallIds(JsonObject assistantMsg) {
        Set<String> ids = new HashSet<>();
        JsonElement tcsE = assistantMsg.get("tool_calls");
        if (tcsE == null || !tcsE.isJsonArray()) return ids;
        JsonArray tcs = tcsE.getAsJsonArray();
        for (JsonElement el : tcs) {
            if (el == null || !el.isJsonObject()) continue;
            String id = stringProp(el.getAsJsonObject(), "id");
            if (id != null && !id.isBlank()) ids.add(id);
        }
        return ids;
    }

    private static String roleOf(JsonObject m) {
        String r = stringProp(m, "role");
        return r == null ? "" : r;
    }

    private static String stringProp(JsonObject o, String key) {
        if (o == null || key == null) return null;
        JsonElement el = o.get(key);
        return (el == null || el.isJsonNull() || !el.isJsonPrimitive()) ? null : el.getAsString();
    }
}
