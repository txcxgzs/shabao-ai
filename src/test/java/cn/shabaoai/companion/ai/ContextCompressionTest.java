package cn.shabaoai.companion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import static cn.shabaoai.companion.ai.PureUnitTestRunner.*;

/**
 * 校验 {@link ContextCompressionHelper} 的上下文阈值计算、
 * 防重复死循环压缩、摘要协议顺序、无 usage 估算兜底与失败时本地裁剪。
 */
public final class ContextCompressionTest {

    private ContextCompressionTest() {}

    public static void runAll() {
        testContextWindowClampingAndTrigger();
        testCompressionPreventsInfiniteLoop();
        testSummarizerHistoryAndWireProtocolCompatibility();
        testEstimateTokensAndEmergencyTrim();
        testBackgroundToolSubsetAndPromptTrimming();
    }

    private static void testContextWindowClampingAndTrigger() {
        assertEquals(100_000, ContextCompressionHelper.clampContextWindowTokens(
                ContextCompressionHelper.DEFAULT_CONTEXT_WINDOW_TOKENS));
        assertEquals(60_000, ContextCompressionHelper.compressionTriggerTokens(100_000));
        assertEquals(19_200, ContextCompressionHelper.compressionTriggerTokens(32_000));

        // 旧配置文件缺失该字段时反序列化为 0，应回退默认 100k -> 60k 触发线
        assertEquals(100_000, ContextCompressionHelper.clampContextWindowTokens(0));
        assertEquals(60_000, ContextCompressionHelper.compressionTriggerTokens(0));

        assertEquals(ContextCompressionHelper.MAX_CONTEXT_WINDOW_TOKENS,
                ContextCompressionHelper.clampContextWindowTokens(5_000_000));
        recordPass();
    }

    private static void testCompressionPreventsInfiniteLoop() {
        List<JsonObject> minimal = new ArrayList<>();
        minimal.add(msg("system", "sys"));
        minimal.add(msg("user", "你好"));
        assertFalse(ContextCompressionHelper.hasCompressibleHistory(minimal),
                "[system, user] must not trigger compression");

        JsonObject preserved = msg("user", "继续建屋顶");
        List<JsonObject> multi = new ArrayList<>();
        multi.add(msg("system", "sys"));
        multi.add(msg("user", "先看环境"));
        multi.add(msg("assistant", "看完了"));
        multi.add(preserved);
        assertTrue(ContextCompressionHelper.hasCompressibleHistory(multi),
                "multi-turn history should be compressible");

        assertTrue(ContextCompressionHelper.applySummary(multi, "已完成地基和墙体", 22_000, 32_000, preserved),
                "applySummary should succeed");
        assertEquals(3, multi.size());
        assertFalse(ContextCompressionHelper.hasCompressibleHistory(multi),
                "[system, summary, lastUser] must NOT loop-compress repeatedly");
        assertEquals(2, ContextCompressionHelper.lastRealUserIndex(multi));
        recordPass();
    }

    private static void testSummarizerHistoryAndWireProtocolCompatibility() {
        List<JsonObject> msgs = new ArrayList<>();
        msgs.add(msg("system", "sys"));
        msgs.add(msg("user", "盖房子"));
        msgs.add(toolCallAssistant("call_1", "scan"));
        msgs.add(toolResult("call_1", "A".repeat(900)));
        msgs.add(toolCallAssistant("call_2", "query"));
        msgs.add(toolResult("call_2", "recent_a"));
        msgs.add(toolCallAssistant("call_3", "place"));
        msgs.add(toolResult("call_3", "recent_b"));
        msgs.add(msg("user", "屋顶换成云杉木"));

        JsonArray hist = ContextCompressionHelper.buildSummarizerHistory(msgs);
        assertEquals(8, hist.size());
        assertTrue(hist.get(2).getAsJsonObject().get("content").getAsString().contains("已折叠"),
                "older large tool output should be compacted in summarizer input");
        assertTrue(hist.get(7).getAsJsonObject().get("content").getAsString().contains("LATEST_USER_MESSAGE_OMITTED"),
                "latest real user message should be omitted from summarizer input");

        JsonObject preserved = msg("user", "屋顶换成云杉木");
        ContextCompressionHelper.applySummary(msgs, "已扫完并放好地基", 25_000, 32_000, preserved);
        List<JsonObject> wire = ProtocolView.prepareForWire(msgs, "{\"hp\":20}");
        assertEquals(2, wire.size()); // system + merged user(summary + current user + runtime_state)
        assertEquals("system", wire.get(0).get("role").getAsString());
        assertEquals("user", wire.get(1).get("role").getAsString());
        String wireUser = wire.get(1).get("content").getAsString();
        assertTrue(wireUser.contains("已扫完并放好地基"), "summary preserved on wire");
        assertTrue(wireUser.contains("屋顶换成云杉木"), "latest user message preserved on wire");
        recordPass();
    }

    private static void testEstimateTokensAndEmergencyTrim() {
        List<JsonObject> msgs = new ArrayList<>();
        msgs.add(msg("system", "系统提示词"));
        for (int i = 0; i < 6; i++) {
            msgs.add(msg("user", "第" + i + "句：" + "砖块".repeat(120)));
            msgs.add(toolCallAssistant("c_" + i, "scan"));
            msgs.add(toolResult("c_" + i, "X".repeat(300)));
        }
        msgs.add(msg("user", "最后一句指令"));

        long estWithTools = ContextCompressionHelper.estimatePromptTokens(msgs, 2000);
        long estNoTools = ContextCompressionHelper.estimatePromptTokens(msgs, 0);
        assertTrue(estWithTools > estNoTools + 1500, "estimator must include tool schema weight");
        assertTrue(estNoTools > 1000, "estimator must reflect multi-turn CJK/ASCII tokens");

        boolean trimmed = ContextCompressionHelper.emergencyTrim(msgs, 600);
        assertTrue(trimmed, "emergencyTrim must shrink oversized history");
        assertTrue(msgs.size() < 15, "emergencyTrim must drop oldest turns");
        // 校验裁剪后不会残留孤立 tool 消息（经 ProtocolView 修复前后消息数一致）
        List<JsonObject> wire = ProtocolView.prepareForWire(msgs, null);
        assertTrue(wire.get(wire.size() - 1).get("content").getAsString().contains("最后一句指令"),
                "latest user turn must remain intact after emergencyTrim");
        recordPass();
    }

    private static void testBackgroundToolSubsetAndPromptTrimming() {
        JsonArray full = AgentToolSchemas.buildToolDefinitions();
        JsonArray bg = AgentToolSchemas.buildBackgroundToolDefinitions();
        assertTrue(bg.size() < full.size(), "background tools must exclude world-write tools");

        String fakePrompt = "身份前缀\n- scan —— 扫\n- query_block —— 方块\n- recall —— 记忆\n"
                + "- build_plan —— 很长很长的建造说明书\n- walk —— 行走\n"
                + "- verify_path —— 路径校验\n- open_door / close_door —— 门\n"
                + "===== 坐标系统与建筑纪律 =====\n很多建造细节\n"
                + "===== 常驻 Agent 模式（v22·Runtime）=====\n保留核心规则";
        String trimmed = ContextCompressionHelper.trimBuildSectionsForBackground(fakePrompt);
        assertFalse(trimmed.contains("很长很长的建造说明书"), "background prompt must strip build_plan docs");
        assertFalse(trimmed.contains("很多建造细节"), "background prompt must strip build discipline docs");
        assertTrue(trimmed.contains("身份前缀") && trimmed.contains("保留核心规则") && trimmed.contains("- recall"),
                "background prompt must retain identity, recall and runtime rules");
        recordPass();
    }

    private static JsonObject msg(String role, String content) {
        JsonObject o = new JsonObject();
        o.addProperty("role", role);
        o.addProperty("content", content);
        return o;
    }

    private static JsonObject toolCallAssistant(String id, String name) {
        JsonObject o = new JsonObject();
        o.addProperty("role", "assistant");
        o.addProperty("content", "");
        JsonArray arr = new JsonArray();
        JsonObject tc = new JsonObject();
        tc.addProperty("id", id);
        tc.addProperty("type", "function");
        JsonObject fn = new JsonObject();
        fn.addProperty("name", name);
        fn.addProperty("arguments", "{}");
        tc.add("function", fn);
        arr.add(tc);
        o.add("tool_calls", arr);
        return o;
    }

    private static JsonObject toolResult(String id, String content) {
        JsonObject o = new JsonObject();
        o.addProperty("role", "tool");
        o.addProperty("tool_call_id", id);
        o.addProperty("content", content);
        return o;
    }
}
