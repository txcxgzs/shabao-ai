package cn.shabaoai.companion.ai;

import cn.shabaoai.companion.ai.mcp.McpClientManagerHeaderTest;

import java.util.Objects;

/**
 * 零外部依赖的纯 Java 单元测试运行器（避免离线环境引入 JUnit 触发依赖解析）。
 */
public final class PureUnitTestRunner {

    private static int passed = 0;

    private PureUnitTestRunner() {}

    public static void main(String[] args) {
        ShapeExpanderTest.runAll();
        BuildGeometryCheckerTest.runAll();
        McpClientManagerHeaderTest.runAll();
        CommandDispatcherTest.runAll();
        ContextCompressionTest.runAll();
        System.out.println("[unitTest] PASS=" + passed + " FAIL=0");
    }

    public static void recordPass() {
        passed++;
    }

    public static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError(msg);
    }

    public static void assertNotNull(Object obj, String msg) {
        if (obj == null) throw new AssertionError(msg);
    }

    public static void assertNull(Object obj, String msg) {
        if (obj != null) throw new AssertionError(msg + " -> was " + obj);
    }

    public static void assertArrayEquals(int[] expected, int[] actual) {
        if (!java.util.Arrays.equals(expected, actual)) {
            throw new AssertionError("Expected " + java.util.Arrays.toString(expected)
                    + " but was " + java.util.Arrays.toString(actual));
        }
    }

    public static <T extends Throwable> T assertThrows(Class<T> type, Runnable block) {
        try {
            block.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("Expected " + type.getName() + " but threw " + t.getClass().getName(), t);
        }
        throw new AssertionError("Expected " + type.getName() + " to be thrown");
    }
}
