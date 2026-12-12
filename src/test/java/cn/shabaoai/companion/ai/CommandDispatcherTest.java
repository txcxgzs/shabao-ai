package cn.shabaoai.companion.ai;

import static cn.shabaoai.companion.ai.PureUnitTestRunner.*;

/**
 * 校验 {@link CommandDispatcher} 与 {@code tp_self} 的多人沙包目标绑定，避免误传他人沙包。
 */
public final class CommandDispatcherTest {

    private CommandDispatcherTest() {}

    public static void runAll() {
        testTpSelfUsesOwnerPlaceholder();
        testSelfCompanionSelectorBinding();
    }

    private static void testTpSelfUsesOwnerPlaceholder() {
        AgentAction action = AgentAction.parse("{\"action\":\"tp_self\",\"args\":{\"x\":10,\"y\":64,\"z\":-5}}");
        assertEquals(AgentAction.Type.COMMAND, action.type);
        assertEquals("tp " + CommandDispatcher.SELF_COMPANION_TARGET + " 10 64 -5", action.queryBlockId);
        assertFalse(action.queryBlockId.contains("limit=1"), "tp_self must not emit unscoped limit=1 selector");
        recordPass();
    }

    private static void testSelfCompanionSelectorBinding() {
        String uuid = "12345678-1234-4abc-8def-1234567890ab";
        String tpSelf = "tp " + CommandDispatcher.SELF_COMPANION_TARGET + " 10 64 -5";
        assertTrue(CommandDispatcher.requiresSelfCompanionTarget(tpSelf), "tp_self placeholder should require binding");
        assertEquals("tp " + uuid + " 10 64 -5", CommandDispatcher.bindSelfCompanionTarget(tpSelf, uuid));

        String legacy = "tp @e[type=shabao_ai:companion,limit=1] 10 64 -5";
        assertTrue(CommandDispatcher.requiresSelfCompanionTarget(legacy), "legacy unscoped tp selector should require binding");
        assertEquals("tp " + uuid + " 10 64 -5", CommandDispatcher.bindSelfCompanionTarget(legacy, uuid));

        assertFalse(CommandDispatcher.requiresSelfCompanionTarget("tp @s 10 64 -5"), "tp @s must not be rewritten");
        assertFalse(CommandDispatcher.requiresSelfCompanionTarget("kill @e[type=zombie,distance=..10]"),
                "kill must not match self companion binding");
        recordPass();
    }
}
