package cn.shabaoai.companion.ai.mcp;

import java.util.LinkedHashMap;
import java.util.Map;

import static cn.shabaoai.companion.ai.PureUnitTestRunner.*;

public final class McpClientManagerHeaderTest {

    public static void runAll() {
        parseAndFormatHeadersRoundTripPreservesCommasInsideValues(); recordPass();
        emptyAndMalformedHeadersAreIgnoredSafely(); recordPass();
    }

    static void parseAndFormatHeadersRoundTripPreservesCommasInsideValues() {
        String raw = "Authorization: Bearer token-123; Accept: application/json, text/event-stream; X-Custom: abc:def";
        Map<String, String> parsed = McpClientManager.parseHeadersText(raw);
        assertEquals(3, parsed.size());
        assertEquals("Bearer token-123", parsed.get("Authorization"));
        assertEquals("application/json, text/event-stream", parsed.get("Accept"));
        assertEquals("abc:def", parsed.get("X-Custom"));

        String formatted = McpClientManager.formatHeadersText(new LinkedHashMap<>(parsed));
        assertEquals(parsed, McpClientManager.parseHeadersText(formatted));
    }

    static void emptyAndMalformedHeadersAreIgnoredSafely() {
        assertTrue(McpClientManager.parseHeadersText(null).isEmpty(), "null raw should be empty");
        assertTrue(McpClientManager.parseHeadersText("   ").isEmpty(), "blank raw should be empty");
        Map<String, String> partial = McpClientManager.parseHeadersText("invalid-no-colon; :empty-key; Valid: ok");
        assertEquals(Map.of("Valid", "ok"), partial);
    }
}
