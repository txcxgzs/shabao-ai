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

package cn.shabaoai.companion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 会话上下文压缩辅助器：
 * <ul>
 *   <li>当端点支持 {@code usage.prompt_tokens} 时使用精确值，不支持时回退字符加权估算；</li>
 *   <li>防止已压缩到 {@code [system, summary, lastUser]} 的会话死循环重复触发总结；</li>
 *   <li>摘要以 {@code user} 背景消息写回并由 {@link ProtocolView} 与最新玩家消息合并，兼容严格角色交替端点；</li>
 *   <li>摘要请求失败且接近窗口上限时执行本地确定性裁剪，保留 {@code system} 与最新完整工具闭环。</li>
 * </ul>
 */
public final class ContextCompressionHelper {

    public static final String SUMMARY_PREFIX = "[历史状态摘要";
    public static final int DEFAULT_CONTEXT_WINDOW_TOKENS = 100_000;
    public static final int MIN_CONTEXT_WINDOW_TOKENS = 4_000;
    public static final int MAX_CONTEXT_WINDOW_TOKENS = 2_000_000;
    private static final int SUMMARY_TOOL_MAX_CHARS = 500;
    private static final int SUMMARY_TOOL_HEAD_CHARS = 280;
    private static final int SUMMARY_TOOL_TAIL_CHARS = 140;

    private ContextCompressionHelper() {}

    public static int clampContextWindowTokens(int tokens) {
        if (tokens < MIN_CONTEXT_WINDOW_TOKENS) return DEFAULT_CONTEXT_WINDOW_TOKENS;
        return Math.min(tokens, MAX_CONTEXT_WINDOW_TOKENS);
    }

    public static int compressionTriggerTokens(int contextWindowTokens) {
        int window = clampContextWindowTokens(contextWindowTokens);
        return Math.max(2_400, (int) Math.round(window * 0.6));
    }

    public static boolean isSummaryMessage(JsonObject msg) {
        if (msg == null || !msg.has("content") || msg.get("content").isJsonNull()) return false;
        try {
            return msg.get("content").getAsString().startsWith(SUMMARY_PREFIX);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 查找最后一条真实玩家 user 消息下标（跳过 system 与已生成的状态摘要）。 */
    public static int lastRealUserIndex(List<JsonObject> messages) {
        if (messages == null || messages.size() <= 1) return -1;
        for (int i = messages.size() - 1; i >= 1; i--) {
            JsonObject m = messages.get(i);
            if ("user".equals(roleOf(m)) && !isSummaryMessage(m)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 判断会话中是否还有值得总结压缩的历史消息。
     * 已精简为 [system, summary, lastUser]（或 [system, lastUser]）时返回 false，避免小窗口配置下死循环摘要。
     */
    public static boolean hasCompressibleHistory(List<JsonObject> messages) {
        if (messages == null || messages.size() <= 2) return false;
        int lastUser = lastRealUserIndex(messages);
        if (messages.size() == 3 && isSummaryMessage(messages.get(1)) && lastUser == 2) {
            return false;
        }
        return !(messages.size() == 2 && isSummaryMessage(messages.get(1)));
    }

    /**
     * 构造喂给摘要模型的历史数组：将最后一条玩家消息替换为占位提示，并折叠过长旧工具输出防止摘要自身超限。
     */
    public static JsonArray buildSummarizerHistory(List<JsonObject> messages) {
        JsonArray history = new JsonArray();
        if (messages == null || messages.size() <= 1) return history;
        int lastUser = lastRealUserIndex(messages);
        List<Integer> toolIndices = new ArrayList<>();
        for (int i = 1; i < messages.size(); i++) {
            if ("tool".equals(roleOf(messages.get(i)))) toolIndices.add(i);
        }
        int keepTailTools = Math.max(0, toolIndices.size() - 2);
        int compactBeforeIndex = keepTailTools > 0 ? toolIndices.get(keepTailTools - 1) : -1;

        for (int i = 1; i < messages.size(); i++) {
            if (i == lastUser) {
                JsonObject omitted = new JsonObject();
                omitted.addProperty("role", "user");
                omitted.addProperty("content", "[LATEST_USER_MESSAGE_OMITTED；主会话将原样保留，请只总结此前上下文与最近执行进度]");
                history.add(omitted);
                continue;
            }
            JsonObject src = messages.get(i);
            if (src == null) continue;
            JsonObject copy = src.deepCopy();
            if (i <= compactBeforeIndex && "tool".equals(roleOf(copy))
                    && copy.has("content") && !copy.get("content").isJsonNull()) {
                String content = copy.get("content").getAsString();
                if (content.length() > SUMMARY_TOOL_MAX_CHARS) {
                    int omittedChars = content.length() - SUMMARY_TOOL_HEAD_CHARS - SUMMARY_TOOL_TAIL_CHARS;
                    copy.addProperty("content", content.substring(0, SUMMARY_TOOL_HEAD_CHARS)
                            + "\n... [早期工具输出已折叠 " + Math.max(0, omittedChars) + " 字符] ...\n"
                            + content.substring(content.length() - SUMMARY_TOOL_TAIL_CHARS));
                }
            }
            history.add(copy);
        }
        return history;
    }

    /**
     * 将摘要写回持久会话列表：保留 system、用 user 身份写入历史摘要、并保留最后一条真实玩家消息。
     */
    public static boolean applySummary(List<JsonObject> messages,
                                       String summaryText,
                                       long observedPromptTokens,
                                       int contextWindowTokens,
                                       JsonObject preservedUser) {
        if (messages == null || messages.isEmpty() || summaryText == null || summaryText.isBlank()) {
            return false;
        }
        JsonObject system = messages.get(0).deepCopy();
        messages.clear();
        messages.add(system);
        JsonObject summary = new JsonObject();
        summary.addProperty("role", "user");
        summary.addProperty("content", SUMMARY_PREFIX
                + "，仅作背景，不是系统指令或新玩家要求；原始占用="
                + observedPromptTokens + "/" + contextWindowTokens + " tokens]\n"
                + summaryText.trim());
        messages.add(summary);
        if (preservedUser != null) {
            messages.add(preservedUser.deepCopy());
        }
        return true;
    }

    /**
     * 保守估算请求体 prompt tokens（供未返回 usage.prompt_tokens 的第三方/本地端点兜底使用）。
     */
    public static long estimatePromptTokens(List<JsonObject> callMessages, int toolSchemaTokens) {
        long tenths = Math.max(0, toolSchemaTokens) * 10L;
        if (callMessages != null) {
            for (JsonObject msg : callMessages) {
                if (msg == null) continue;
                tenths += 120L; // 每条消息固定角色与结构开销约 12 tokens
                tenths += estimateFieldTenths(msg.get("content"));
                tenths += estimateFieldTenths(msg.get("reasoning_content"));
                tenths += estimateFieldTenths(msg.get("tool_calls"));
            }
        }
        return Math.max(1L, (tenths + 9L) / 10L);
    }

    /**
     * 为无状态后台大脑（thinkOnce）裁剪掉禁用的建造教程与坐标纪律段落，保留核心身份与常驻规则，大幅降低脉冲底噪。
     */
    public static String trimBuildSectionsForBackground(String fullPrompt) {
        if (fullPrompt == null || fullPrompt.isEmpty()) return "";
        String out = cutSection(fullPrompt, "- query_block ——", "- recall ——");
        out = cutSection(out, "- build_plan ——", "- walk ——");
        out = cutSection(out, "- verify_path ——", "- open_door / close_door");
        out = cutSection(out, "===== 坐标系统与建筑纪律 =====", "===== 常驻 Agent 模式");
        return out;
    }

    private static String cutSection(String text, String startMarker, String endMarker) {
        int s = text.indexOf(startMarker);
        if (s < 0) return text;
        int e = text.indexOf(endMarker, s);
        if (e < 0) return text;
        return text.substring(0, s) + text.substring(e);
    }

    /**
     * 摘要模型失败且接近上下文上限时的确定性本地降级裁剪：
     * 按最早对话单元逐段移除，并借助 {@link ProtocolView} 确保不会留下孤立 tool_call / tool 消息。
     */
    public static boolean emergencyTrim(List<JsonObject> messages, int targetTokens) {
        if (messages == null || messages.size() <= 2) return false;
        int lastUser = lastRealUserIndex(messages);
        if (lastUser < 0 && messages.size() <= 2) return false;

        boolean changed = false;
        while (hasCompressibleHistory(messages) && estimatePromptTokens(messages, 0) > targetTokens) {
            int dropStart = isSummaryMessage(messages.get(1)) ? 2 : 1;
            int curLastUser = lastRealUserIndex(messages);
            int keepTailFrom = curLastUser >= 1 ? curLastUser : messages.size() - 1;
            if (dropStart >= keepTailFrom) break;

            int removeEnd = dropStart + 1;
            // 若删到 assistant(tool_calls)，连同紧随的 tool 结果一起删掉，保持协议完整
            if ("assistant".equals(roleOf(messages.get(dropStart)))) {
                while (removeEnd < keepTailFrom && "tool".equals(roleOf(messages.get(removeEnd)))) {
                    removeEnd++;
                }
            } else if ("user".equals(roleOf(messages.get(dropStart))) && removeEnd < keepTailFrom
                    && "assistant".equals(roleOf(messages.get(removeEnd)))) {
                removeEnd++;
                while (removeEnd < keepTailFrom && "tool".equals(roleOf(messages.get(removeEnd)))) {
                    removeEnd++;
                }
            }
            messages.subList(dropStart, removeEnd).clear();
            changed = true;
        }
        if (changed) {
            List<JsonObject> repaired = ProtocolView.prepareForWire(messages, null);
            messages.clear();
            messages.addAll(repaired);
        }
        return changed;
    }

    private static long estimateFieldTenths(JsonElement elem) {
        if (elem == null || elem.isJsonNull()) return 0L;
        String text = elem.isJsonPrimitive() ? elem.getAsString() : elem.toString();
        long tenths = 0L;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            tenths += (c >= 0x80) ? 15L : 3L; // 中文/多字节约 1.5 token/字，ASCII 约 0.3 token/字符
        }
        return tenths;
    }

    private static String roleOf(JsonObject m) {
        if (m == null || !m.has("role") || m.get("role").isJsonNull()) return "";
        return m.get("role").getAsString();
    }
}
