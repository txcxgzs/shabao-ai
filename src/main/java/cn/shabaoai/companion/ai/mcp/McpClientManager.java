/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai.mcp;

import cn.shabaoai.companion.ai.AgentLogger;
import cn.shabaoai.companion.config.ModConfig;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 零外部 SDK 依赖的轻量级 MCP (Model Context Protocol 2025-11-25) 客户端。
 *
 * <p>基于 JDK 原生 {@link HttpClient} 与 {@link ProcessBuilder} + Gson 实现，彻底避免引入
 * Jackson 3 / Tomcat / Reactor 导致与 Minecraft/Fabric 类加载器冲突：
 * <ul>
 *   <li>支持 {@code http}（Streamable HTTP POST，兼容 JSON 与 SSE 答复，追踪 {@code Mcp-Session-Id}）</li>
 *   <li>支持 {@code stdio}（本地 MCP 子进程换行 JSON-RPC 2.0 通讯）</li>
 *   <li>自动将发现的外部工具暴露为 {@code mcp_<server>_<tool>} 供大模型直接调用</li>
 * </ul>
 */
public final class McpClientManager {

    private static final String PROTOCOL_VERSION = "2025-11-25";
    private static final McpClientManager INSTANCE = new McpClientManager();
    private static final Gson GSON = new Gson();
    private static final ExecutorService MCP_EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "shabao-ai-mcp");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .executor(MCP_EXEC)
            .build();

    private final Map<String, ServerLink> links = new ConcurrentHashMap<>();
    private final Map<String, RegisteredTool> toolsByExposedName = new ConcurrentHashMap<>();
    private final List<ServerStatus> lastStatuses = new ArrayList<>();

    private record RegisteredTool(
            String exposedName,
            String serverName,
            String remoteName,
            String description,
            JsonObject inputSchema
    ) {}

    private interface ServerLink extends AutoCloseable {
        JsonObject request(String method, JsonObject params) throws Exception;
        void notify(String method, JsonObject params);
        @Override void close();
    }

    private static final class HttpLink implements ServerLink {
        private final String url;
        private final Map<String, String> headers;
        private final AtomicLong nextId = new AtomicLong(1);
        private volatile String sessionId;

        HttpLink(String url, Map<String, String> headers) {
            this.url = url.trim();
            this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        @Override
        public JsonObject request(String method, JsonObject params) throws Exception {
            JsonObject rpc = buildRpc(nextId.getAndIncrement(), method, params);
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", PROTOCOL_VERSION)
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(rpc), StandardCharsets.UTF_8));
            if (sessionId != null && !sessionId.isBlank()) {
                req.header("Mcp-Session-Id", sessionId);
            }
            for (var e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    req.header(e.getKey(), e.getValue());
                }
            }
            HttpResponse<String> resp = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            resp.headers().firstValue("Mcp-Session-Id").ifPresent(id -> sessionId = id);
            if (resp.statusCode() / 100 != 2) {
                throw new IllegalStateException("MCP HTTP " + resp.statusCode() + ": " + resp.body());
            }
            String ctype = resp.headers().firstValue("Content-Type").orElse("");
            String body = resp.body() == null ? "" : resp.body().trim();
            if (ctype.contains("text/event-stream")) {
                body = extractLastSseJson(body);
            }
            if (body.isEmpty()) return new JsonObject();
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (json.has("error") && !json.get("error").isJsonNull()) {
                throw new IllegalStateException("MCP JSON-RPC error: " + json.get("error"));
            }
            return json.has("result") && json.get("result").isJsonObject()
                    ? json.getAsJsonObject("result") : new JsonObject();
        }

        @Override
        public void notify(String method, JsonObject params) {
            try {
                JsonObject rpc = buildNotification(method, params);
                HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json")
                        .header("MCP-Protocol-Version", PROTOCOL_VERSION)
                        .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(rpc), StandardCharsets.UTF_8));
                if (sessionId != null && !sessionId.isBlank()) req.header("Mcp-Session-Id", sessionId);
                for (var e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) req.header(e.getKey(), e.getValue());
                }
                HTTP.sendAsync(req.build(), HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) {}
        }

        @Override
        public void close() {
            // Stateless/HTTP transport nothing persistent to destroy
        }

        private static String extractLastSseJson(String sseBody) {
            String last = "";
            for (String line : sseBody.split("\n")) {
                String t = line.trim();
                if (t.startsWith("data:")) {
                    String data = t.substring(5).trim();
                    if (!data.isEmpty() && !data.equals("[DONE]")) last = data;
                }
            }
            return last;
        }
    }

    private static final class StdioLink implements ServerLink {
        private final Process process;
        private final BufferedWriter writer;
        private final Map<Long, CompletableFuture<JsonObject>> inflight = new ConcurrentHashMap<>();
        private final AtomicLong nextId = new AtomicLong(1);
        private volatile boolean closed;

        StdioLink(String command, List<String> args) throws Exception {
            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            if (args != null) cmd.addAll(args);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            this.process = pb.start();
            this.writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread readerThread = new Thread(this::readLoop, "shabao-mcp-stdio");
            readerThread.setDaemon(true);
            readerThread.start();
        }

        private void readLoop() {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!closed && (line = br.readLine()) != null) {
                    String t = line.trim();
                    if (t.isEmpty()) continue;
                    try {
                        JsonObject msg = JsonParser.parseString(t).getAsJsonObject();
                        if (msg.has("id") && msg.get("id").isJsonPrimitive()) {
                            long id = msg.get("id").getAsLong();
                            CompletableFuture<JsonObject> f = inflight.remove(id);
                            if (f != null) f.complete(msg);
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception e) {
                failAll(e);
            } finally {
                failAll(new IllegalStateException("MCP stdio 进程已退出"));
            }
        }

        private void failAll(Throwable t) {
            for (var e : inflight.entrySet()) {
                CompletableFuture<JsonObject> f = inflight.remove(e.getKey());
                if (f != null) f.completeExceptionally(t);
            }
        }

        @Override
        public JsonObject request(String method, JsonObject params) throws Exception {
            if (closed || !process.isAlive()) throw new IllegalStateException("MCP stdio 未运行");
            long id = nextId.getAndIncrement();
            CompletableFuture<JsonObject> future = new CompletableFuture<>();
            inflight.put(id, future);
            String payload = GSON.toJson(buildRpc(id, method, params));
            synchronized (writer) {
                writer.write(payload);
                writer.newLine();
                writer.flush();
            }
            JsonObject msg = future.get(20, TimeUnit.SECONDS);
            if (msg.has("error") && !msg.get("error").isJsonNull()) {
                throw new IllegalStateException("MCP JSON-RPC error: " + msg.get("error"));
            }
            return msg.has("result") && msg.get("result").isJsonObject()
                    ? msg.getAsJsonObject("result") : new JsonObject();
        }

        @Override
        public void notify(String method, JsonObject params) {
            if (closed || !process.isAlive()) return;
            try {
                String payload = GSON.toJson(buildNotification(method, params));
                synchronized (writer) {
                    writer.write(payload);
                    writer.newLine();
                    writer.flush();
                }
            } catch (Exception ignored) {}
        }

        @Override
        public void close() {
            closed = true;
            try { process.destroyForcibly(); } catch (Exception ignored) {}
            failAll(new IllegalStateException("MCP 连接已关闭"));
        }
    }

    private McpClientManager() {}

    public static McpClientManager get() {
        return INSTANCE;
    }

    /** 按配置重新连接全部启用的 MCP 服务并刷新可用工具列表 */
    public synchronized void refresh(List<ModConfig.McpServer> servers) {
        shutdownAll();
        lastStatuses.clear();
        if (servers == null || servers.isEmpty()) return;

        for (ModConfig.McpServer cfg : servers) {
            if (cfg == null || cfg.name() == null || cfg.name().isBlank()) continue;
            String sName = cfg.name().trim();
            String transport = cfg.transport() == null ? "http" : cfg.transport().trim();
            if (!cfg.enabled()) {
                lastStatuses.add(new ServerStatus(sName, transport, false, 0, ""));
                continue;
            }
            try {
                ServerLink link = createLink(cfg);
                if (link == null) {
                    lastStatuses.add(new ServerStatus(sName, transport, true, 0, "未配置有效的 URL 或命令"));
                    continue;
                }
                initializeHandshake(link);
                List<RegisteredTool> discovered = fetchTools(sName, link);
                links.put(sName, link);
                for (RegisteredTool t : discovered) {
                    toolsByExposedName.put(t.exposedName(), t);
                }
                lastStatuses.add(new ServerStatus(sName, transport, true, discovered.size(), ""));
                AgentLogger.logInfo("MCP 服务已连接: " + sName + " (" + cfg.transport() + ") 工具数=" + discovered.size());
            } catch (Exception e) {
                String msg = e.getMessage() != null && !e.getMessage().isBlank()
                        ? e.getMessage() : e.getClass().getSimpleName();
                lastStatuses.add(new ServerStatus(sName, transport, true, 0, msg));
                AgentLogger.logError(0, "MCP 服务连接失败 [" + sName + "]: " + msg);
            }
        }
    }

    public synchronized void shutdownAll() {
        toolsByExposedName.clear();
        for (ServerLink link : links.values()) {
            try { link.close(); } catch (Exception ignored) {}
        }
        links.clear();
    }

    public record ToolInfo(String serverName, String remoteName, String exposedName, String description) {}
    public record ServerStatus(String name, String transport, boolean enabled, int toolCount, String error) {}

    public synchronized List<ServerStatus> snapshotStatuses() {
        return List.copyOf(lastStatuses);
    }

    /** 解析 "Key: Value; Key2: Value2" 形式的 HTTP 请求头文本。 */
    public static Map<String, String> parseHeadersText(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String entry : raw.split("[;\r\n]+")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) continue;
            int colon = trimmed.indexOf(':');
            if (colon <= 0) continue;
            String k = trimmed.substring(0, colon).trim();
            String v = trimmed.substring(colon + 1).trim();
            if (!k.isEmpty()) out.put(k, v);
        }
        return out;
    }

    /** 把 HTTP 请求头 Map 序列化为单行可读的 "Key: Value; Key2: Value2" 字符串。 */
    public static String formatHeadersText(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (var e : headers.entrySet()) {
            if (e.getKey() == null || e.getKey().isBlank()) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey().trim()).append(": ")
                    .append(e.getValue() == null ? "" : e.getValue().trim());
        }
        return sb.toString();
    }

    public synchronized List<ToolInfo> snapshotTools() {
        List<ToolInfo> out = new ArrayList<>();
        for (RegisteredTool t : toolsByExposedName.values()) {
            out.add(new ToolInfo(t.serverName(), t.remoteName(), t.exposedName(), t.description()));
        }
        return out;
    }

    public boolean hasTool(String exposedName) {
        return exposedName != null && toolsByExposedName.containsKey(exposedName);
    }

    public int toolCount() {
        return toolsByExposedName.size();
    }

    /** 构造 OpenAI function-calling 兼容的工具定义数组增量 */
    public JsonArray buildOpenAiToolDefinitions() {
        JsonArray arr = new JsonArray();
        for (RegisteredTool t : toolsByExposedName.values()) {
            JsonObject tool = new JsonObject();
            tool.addProperty("type", "function");
            JsonObject fn = new JsonObject();
            fn.addProperty("name", t.exposedName());
            fn.addProperty("description", "[MCP:" + t.serverName() + "] " + t.description());
            fn.add("parameters", t.inputSchema() != null ? t.inputSchema().deepCopy() : defaultEmptySchema());
            tool.add("function", fn);
            arr.add(tool);
        }
        return arr;
    }

    public CompletableFuture<String> callToolAsync(String exposedName, JsonObject args) {
        RegisteredTool tool = toolsByExposedName.get(exposedName);
        if (tool == null) {
            return CompletableFuture.completedFuture("错误：未知 MCP 工具 " + exposedName);
        }
        ServerLink link = links.get(tool.serverName());
        if (link == null) {
            return CompletableFuture.completedFuture("错误：MCP 服务 " + tool.serverName() + " 当前未连接");
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                JsonObject params = new JsonObject();
                params.addProperty("name", tool.remoteName());
                params.add("arguments", args == null ? new JsonObject() : args);
                JsonObject result = link.request("tools/call", params);
                return formatToolCallResult(result);
            } catch (Exception e) {
                return "失败：调用 MCP 工具 " + exposedName + " 异常：" + e.getMessage();
            }
        }, MCP_EXEC);
    }

    private static ServerLink createLink(ModConfig.McpServer cfg) throws Exception {
        String transport = cfg.transport() == null ? "" : cfg.transport().trim().toLowerCase();
        if ("http".equals(transport) || "streamable_http".equals(transport) || "sse".equals(transport)) {
            if (cfg.url() == null || cfg.url().isBlank()) return null;
            return new HttpLink(cfg.url(), cfg.headers());
        }
        if ("stdio".equals(transport)) {
            if (cfg.command() == null || cfg.command().isBlank()) return null;
            return new StdioLink(cfg.command().trim(), cfg.args());
        }
        return null;
    }

    private static void initializeHandshake(ServerLink link) throws Exception {
        JsonObject params = new JsonObject();
        params.addProperty("protocolVersion", PROTOCOL_VERSION);
        JsonObject caps = new JsonObject();
        params.add("capabilities", caps);
        JsonObject clientInfo = new JsonObject();
        clientInfo.addProperty("name", "shabao-ai-companion");
        clientInfo.addProperty("version", "0.1.0");
        params.add("clientInfo", clientInfo);
        link.request("initialize", params);
        link.notify("notifications/initialized", new JsonObject());
    }

    private static List<RegisteredTool> fetchTools(String serverName, ServerLink link) throws Exception {
        List<RegisteredTool> out = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 10; page++) {
            JsonObject params = new JsonObject();
            if (cursor != null) params.addProperty("cursor", cursor);
            JsonObject res = link.request("tools/list", params);
            if (res.has("tools") && res.get("tools").isJsonArray()) {
                for (JsonElement el : res.getAsJsonArray("tools")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject obj = el.getAsJsonObject();
                    String remoteName = str(obj, "name", "");
                    if (remoteName.isEmpty()) continue;
                    String desc = str(obj, "description", "外部 MCP 工具 " + remoteName);
                    JsonObject schema = obj.has("inputSchema") && obj.get("inputSchema").isJsonObject()
                            ? obj.getAsJsonObject("inputSchema") : defaultEmptySchema();
                    String exposed = sanitizeToolName("mcp_" + serverName + "_" + remoteName);
                    out.add(new RegisteredTool(exposed, serverName, remoteName, desc, schema));
                }
            }
            cursor = res.has("nextCursor") && !res.get("nextCursor").isJsonNull()
                    ? res.get("nextCursor").getAsString() : null;
            if (cursor == null || cursor.isBlank()) break;
        }
        return out;
    }

    private static String formatToolCallResult(JsonObject result) {
        if (result == null) return "";
        boolean isError = result.has("isError") && result.get("isError").getAsBoolean();
        StringBuilder sb = new StringBuilder();
        if (isError) sb.append("失败：");
        if (result.has("content") && result.get("content").isJsonArray()) {
            for (JsonElement el : result.getAsJsonArray("content")) {
                if (!el.isJsonObject()) continue;
                JsonObject c = el.getAsJsonObject();
                String type = str(c, "type", "text");
                if ("text".equals(type) && c.has("text")) {
                    if (sb.length() > 0 && !isError) sb.append('\n');
                    sb.append(c.get("text").getAsString());
                } else {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(GSON.toJson(c));
                }
            }
        }
        if (sb.isEmpty() && result.has("structuredContent")) {
            sb.append(GSON.toJson(result.get("structuredContent")));
        }
        return sb.toString();
    }

    private static String sanitizeToolName(String raw) {
        String clean = raw.replaceAll("[^a-zA-Z0-9_-]", "_");
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }

    private static JsonObject defaultEmptySchema() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "object");
        o.add("properties", new JsonObject());
        return o;
    }

    private static JsonObject buildRpc(long id, String method, JsonObject params) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.addProperty("id", id);
        o.addProperty("method", method);
        o.add("params", params == null ? new JsonObject() : params);
        return o;
    }

    private static JsonObject buildNotification(String method, JsonObject params) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.addProperty("method", method);
        o.add("params", params == null ? new JsonObject() : params);
        return o;
    }

    private static String str(JsonObject o, String k, String def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
    }
}
