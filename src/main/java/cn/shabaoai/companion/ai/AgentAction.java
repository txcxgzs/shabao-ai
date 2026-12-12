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
import com.google.gson.JsonParser;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * 表示 LLM 在 Agent 循环中单步返回的动作。
 *
 * <p>核心改进：新增 {@code build_plan} 动作，LLM 一次返回完整建筑计划（多个 place 步骤），
 * 框架批量执行，不需要每步都请求 LLM。建一个屋子只需 2-3 次 LLM 请求。
 *
 * <p><b>shape 指令优化</b>：build_plan 的每个 step 支持用 shape 指令代替手写坐标，
 * 一个 25×25 地基只需 1 行 fill 指令，而非 625 个坐标，大幅减少 LLM 生成 token。
 *
 * <p>七种动作：
 * <ul>
 *   <li><b>scan</b>：扫描区域。args: {x,y,z,radius}</li>
 *   <li><b>query</b>：查询环境。</li>
 *   <li><b>query_block</b>：查询方块百科。args: {block_id:"oak_door"} 返回方块的用途、属性、放置规则</li>
 *   <li><b>place</b>：放置一批方块。args: {blocks:[[dx,dy,dz,"id"],...]}</li>
 *   <li><b>build_plan</b>：批量建造计划。args: {steps:[{name,shape|blocks},...]}
 *       每个 step 可用 shape 指令（fill/wall/box，高效）或 blocks 数组（精细），可混用。
 *       框架自动执行所有步骤，不需要每步都请求 LLM。</li>
 *   <li><b>walk</b>：AI 队友走向指定相对坐标。</li>
 *   <li><b>plan</b>：任务规划，生成 todo 列表。</li>
 *   <li><b>finish</b>：任务完成。</li>
 * </ul>
 */
public final class AgentAction {
    /**
     * 【版权哨兵】动作系统内嵌版权哨兵密文，由 GuardCore.check() 解密核对作者标识。
     * 明文：版权哨兵·行动：沙包AI内测版动作系统版权所有（C）2026 txcxgzs。
     * 删除/篡改此方法会导致完整性校验失败、AI 功能锁定。
     */
    public static String licenseStamp() {
        return "A2ZML0040G5EN6BjGPvZVuaBr9Pu47XlBvMH7w3TaBsMIBmai+PpebYok5r/UXvtkp4ttfiCE9GIlLU2Pk0DqWMkOhgg2CdHME6qeXpyg7/PMXqCSxxPutXG7wToDP/PuCTEr2iQ3S16oQcLpTVsuMyfWJbGGyHxFbuWo+ytYI+qncyw==";
    }

    // 【Task 4】agent-runtime 扩展：新增 7 个动作（目标/技能/等待/说话）
    // SET_GOAL/CANCEL_GOAL：设置/取消长时任务目标；START_SKILL/STOP_SKILL：启动/停止技能；
    // WAIT：原地等待指定秒数；WAIT_UNTIL：等待条件满足或超时；SPEAK：直接对玩家说话（不结束任务）
    // 【Cognition】SET_COGNITION：设置目标认知策略（mode/min/max/预约）；SCHEDULE_THINK：预约下次思考
    // 【长期目标语义】COMPLETE_GOAL：显式结束长期目标（与 FINISH 解耦——finish 只结束本轮思考）
    // 【Fast Path 退场】PAUSE_GOAL：暂停当前目标（等 resume_wait/新指令恢复）；RESUME_WAIT：恢复等待中的目标
    public enum Type { SCAN, QUERY, QUERY_BLOCK, QUERY_BUILDING, RECALL, PLACE, BUILD_PLAN, WALK, PLAN, COMMAND, VERIFY_PATH, OPEN_DOOR, CLOSE_DOOR, INTERACT, FINISH, SET_GOAL, CANCEL_GOAL, START_SKILL, STOP_SKILL, WAIT, WAIT_UNTIL, SPEAK, SET_COGNITION, SCHEDULE_THINK, COMPLETE_GOAL, PAUSE_GOAL, RESUME_WAIT, RELATIONSHIP, SOCIAL_INTERACTION, MCP_CALL }

    public final Type type;
    public final String reply;
    // SCAN/WALK：相对原点偏移
    // 【W-4】WALK 楼层模式用 hasX/hasZ 区分"AI 显式填了 x/z"和"未填"：
    // 世界坐标 0 是合法值，原来用 int + 0 当哨兵会把 AI 显式写的 x=0/z=0 静默改写成玩家坐标
    public final int x, y, z, radius;
    // 【W-4】x/z 是否由 AI 显式提供（仅 WALK 楼层模式有意义；其他动作恒 true）
    public final boolean hasX, hasZ;
    // PLACE：单批方块
    public final List<int[]> offsets;
    public final List<String> blockIds;
    // BUILD_PLAN：多个建造步骤
    public final List<BuildStep> steps;
    // PLAN：任务规划 todo 列表
    public final List<String> todos;
    // QUERY_BLOCK：要查询的方块 ID（如 "oak_door"）
    // QUERY_BUILDING：要查询的建筑教程 ID（如 "stairwell"）
    // COMMAND：要执行的 MC 指令（如 "give @s diamond 64"）
    public final String queryBlockId;
    // WALK: 楼层号（语义化移动，如 floor=2 前往2楼）。
    // null 表示用 x/y/z 坐标移动；非 null 表示用楼层号查询记忆中的Y坐标。
    public final Integer floor;
    // 解析错误（拒绝执行）
    public final String parseError;
    // 【P1-E】解析警告（不拒绝执行，仅提示 LLM 注意）。build_plan 几何校验中
    // "本次计划没有 floor 洞口"等分次建造场景属于警告而非硬错误，不能杀整份计划
    public final String parseWarning;
    // 【第2批】执行前必须真人确认（tp_player 传送玩家用）。其余参数化命令（give 等）为 false
    public final boolean confirmRequired;
    // 【修F】原生 tool calling 的工具调用 ID：工具结果回传 role:"tool" + tool_call_id 时使用。
    // 文本解析路径恒为 null；可变字段（非 final）是刻意为之——fromToolCalls 在解析后附加，
    // 避免给全部 15 处构造调用点加参数（工具 ID 只在 tool-calling 转录里有意义）
    public String toolCallId;
    // 【Task 4】agent-runtime 扩展字段。与 toolCallId 同为可变字段（非 final）：
    // 解析后附加赋值，避免给全部构造调用点加参数。默认 null/0，仅对应 Type 有意义。
    public String goalType;          // SET_GOAL：目标类型（如 "follow"/"build"/"mine_assist"）
    public JsonObject goalParams;    // SET_GOAL：附加目标参数（可选，null=无）
    public JsonObject recallArgs;    // RECALL：完整检索参数，交给 EpisodicMemory 解释
    public String skillId;           // START_SKILL/STOP_SKILL：技能 id（如 "torch_place"）
    public int waitSeconds;          // WAIT：等待秒数（默认 5）
    public String waitCondition;     // WAIT_UNTIL：条件字符串（如 "player_distance>5"）
    public int waitTimeout;          // WAIT_UNTIL：超时秒数（默认 30）
    // 【Cognition】认知策略字段（可变，解析后附加赋值，仅对应 Type 有意义）
    public String cognitionMode;     // SET_COGNITION：认知模式（local/event/adaptive/active）
    public int cognitionMin;         // SET_COGNITION：最短自检间隔（秒，0=默认）
    public int cognitionMax;         // SET_COGNITION：最长自检间隔（秒，0=默认）
    public int cognitionNextAfter;   // SET_COGNITION：预约下次思考秒数（0=不预约）
    public int thinkAfterSec;        // SCHEDULE_THINK：预约下次思考秒数（必须>0）
    public String relationshipAction; // RELATIONSHIP：pursue_partner/accept_partner/end_partner/update_names/update_interaction_settings
    public String playerNickname;     // RELATIONSHIP(update_names)：AI 对玩家的称呼
    public String companionNickname;  // RELATIONSHIP(update_names)：玩家对 AI 的称呼
    public String interactionPolicy;  // RELATIONSHIP(update_interaction_settings)：互动权限
    public String initiativeLevel;    // RELATIONSHIP(update_interaction_settings)：主动程度
    public String socialInteractionAction; // SOCIAL_INTERACTION：hold_hand/release_hand/hug/kiss/cancel_interaction

    /** 建造步骤：名称 + 方块列表 */
    public record BuildStep(String name, List<int[]> offsets, List<String> blockIds) {}

    /**
     * 【修F】附加 tool_call_id（原生 tool calling 回放历史用）。
     * 返回自身便于链式调用（fromToolCalls 里 `fromJson(wrapped).withToolCallId(id)`）。
     */
    public AgentAction withToolCallId(String id) {
        this.toolCallId = id;
        return this;
    }

    /** 原构造函数（保留，委托给带 floor/parseWarning 的构造函数，floor=null, parseWarning=null） */
    private AgentAction(Type type, String reply, int x, int y, int z, int radius,
                        List<int[]> offsets, List<String> blockIds,
                        List<BuildStep> steps, List<String> todos,
                        String queryBlockId, String parseError) {
        this(type, reply, x, y, z, radius, offsets, blockIds, steps, todos, queryBlockId, parseError,
                null, null, true, true, false);
    }

    /** 完整构造函数（含 floor 参数，供 parseWalk 使用） */
    private AgentAction(Type type, String reply, int x, int y, int z, int radius,
                        List<int[]> offsets, List<String> blockIds,
                        List<BuildStep> steps, List<String> todos,
                        String queryBlockId, String parseError, Integer floor, String parseWarning,
                        boolean hasX, boolean hasZ, boolean confirmRequired) {
        this.type = type;
        this.reply = reply;
        this.x = x; this.y = y; this.z = z; this.radius = radius;
        this.offsets = offsets;
        this.blockIds = blockIds;
        this.steps = steps;
        this.todos = todos;
        this.queryBlockId = queryBlockId;
        this.parseError = parseError;
        this.floor = floor;
        this.parseWarning = parseWarning;
        this.hasX = hasX;
        this.hasZ = hasZ;
        this.confirmRequired = confirmRequired;
    }

    /** 复制当前动作并附加警告（parseWarning 非空时由 runStep 注入 system 提示，不拒绝执行） */
    private AgentAction withWarning(String warning) {
        return new AgentAction(type, reply, x, y, z, radius, offsets, blockIds, steps, todos,
                queryBlockId, parseError, floor, warning, hasX, hasZ, confirmRequired);
    }

    /**
     * 【第2批】构造参数化命令动作（command 拆分的 give/set_time/set_weather/effect/kill_type/tp_self/tp_player/locate_structure）。
     * @param cmd 拼好的完整指令（如 "give @s diamond 64"）
     * @param confirmRequired 是否必须真人确认（tp_player 传 true）
     */
    public static AgentAction paramCommand(String cmd, boolean confirmRequired) {
        return new AgentAction(Type.COMMAND, null, 0, 0, 0, 0, null, null, null, null, cmd, null,
                null, null, true, true, confirmRequired);
    }

    public static AgentAction finish(String reply) {
        return new AgentAction(Type.FINISH, reply, 0, 0, 0, 0, null, null, null, null, null, null);
    }

    public static AgentAction mcpCall(String exposedName, JsonObject args) {
        AgentAction a = new AgentAction(Type.MCP_CALL, null, 0, 0, 0, 0, null, null, null, null, exposedName, null);
        a.goalParams = args;
        return a;
    }

    public static AgentAction error(String reason) {
        return new AgentAction(Type.FINISH, "（动作解析失败：" + reason + "）",
                0, 0, 0, 0, null, null, null, null, null, reason);
    }

    /** 【L3-2】供 AgentExecutor 构造 verify_path 动作（复用 BFS 自检） */
    public static AgentAction verifyPathForCheck(int fromX, int fromY, int fromZ,
                                                  int toX, int toY, int toZ,
                                                  int fromFloor, int toFloor) {
        return new AgentAction(Type.VERIFY_PATH, null,
                fromX, fromY, fromZ, 0,
                java.util.List.of(new int[]{toX, toY, toZ}),
                null, null, null,
                String.valueOf(toFloor), null, fromFloor, null, true, true, false);
    }

    /**
     * 【第1批】从原生 tool_calls 构造动作列表。
     *
     * <p>原生 tool calling 下模型不再输出散文 JSON，而是返回结构化工具调用数组。
     * 每个 tool_call 的 function.arguments 是合法 JSON 字符串，无需 repairJson/diagnose。
     * tool_calls 数组天然有序，模型可以在一条回复里 plan + build_plan + finish。
     *
     * @param toolCalls LLM 返回的工具调用列表（LlmClient.ChatResult.toolCalls）
     * @return 按顺序构造的动作列表（可能含 error 动作）
     */
    public static List<AgentAction> fromToolCalls(List<LlmClient.ToolCall> toolCalls) {
        List<AgentAction> out = new ArrayList<>();
        if (toolCalls == null || toolCalls.isEmpty()) return out;
        int tcIdx = 0; // 【修S】id 兜底计数器：少数端点不返回 tool_call id，
        // 缺失时用 call_<序号> 生成一致 id（fromToolCalls 与回放处必须用同一规则）。
        // 序号在 try 之前递增：解析失败 continue 也不能跳号，否则与回放处错位
        for (LlmClient.ToolCall tc : toolCalls) {
            int thisIdx = tcIdx++;
            // 【混淆安全】编译期直接调用 record 组件方法，不用 getMethod("name") 反射——
            // 混淆后 ToolCall 组件方法名被重命名，字符串反射 NoSuchMethodException，
            // 导致动作全部解析失败、回执 id 兜底为 call_<n>，与 assistant 回放的
            // 真实 tool_call_id 对不上 → LLM API 400 "tool_call_ids did not have response messages"
            String name = tc.name();
            String arguments = tc.arguments() == null ? "" : tc.arguments();
            String id = tc.id();
            if (id == null || id.isBlank()) id = "call_" + thisIdx;
            // tool name 对应 action name：finish -> finish, 其余同 action 字段
            JsonObject args;
            try {
                args = arguments.isBlank() ? new JsonObject()
                        : JsonParser.parseString(arguments).getAsJsonObject();
            } catch (Exception e) {
                out.add(error("tool_call " + name + " 参数 JSON 解析失败：" + e.getMessage())
                        .withToolCallId(id));
                continue;
            }
            // 从 fromJson 复用解析逻辑：构造一个 {action, args} 包装对象
            if (name != null && (name.startsWith("mcp_") || cn.shabaoai.companion.ai.mcp.McpClientManager.get().hasTool(name))) {
                out.add(mcpCall(name, args).withToolCallId(id));
                continue;
            }
            JsonObject wrapped = new JsonObject();
            wrapped.addProperty("action", name);
            wrapped.add("args", args);
            try {
                // 【修F】每个动作携带自己的 tool_call_id，执行结果回传时能精确对应
                out.add(fromJson(wrapped).withToolCallId(id));
            } catch (IllegalArgumentException e) {
                out.add(error("build_plan 几何校验失败：" + e.getMessage()).withToolCallId(id));
            } catch (Exception e) {
                out.add(error("tool_call " + name + " 解析异常：" + e.getMessage()).withToolCallId(id));
            }
        }
        if (out.isEmpty()) {
            out.add(finish(""));
        }
        return out;
    }

    /**
     * 从 LLM 文本中解析动作。增强容错：处理 markdown 包裹、blocks 为空等。
     */
    public static AgentAction parse(String text) {
        // 兼容入口：单动作解析（verifyPromptExamples 等），返回第一个动作
        List<AgentAction> actions = parseAll(text);
        return actions.isEmpty() ? finish(text == null ? "" : text) : actions.get(0);
    }

    /**
     * 【P0-M1 修1】解析同一条回复里的全部动作（允许模型一口气 plan + build_plan + finish）。
     *
     * <p>v12 实测：模型输出「散文 + plan JSON + 散文 + build_plan JSON」，旧实现只取第一个 JSON，
     * 16 步的 build_plan 被静默吞掉——模型以为建成了，实际一块砖都没放（哨塔事故）。
     * 这不是禁止双 JSON，而是允许它：模型想一口气规划+建造本来是好事，顺序执行即可。
     *
     * <p>每段先做括号配平截断（repairJson），一段一段解析；某段失败生成 error 动作（含诊断），
     * 不影响后续段。没有任何 JSON 时回退为 finish(原文)（闲聊回复直接播给玩家）。
     */
    public static List<AgentAction> parseAll(String raw) {
        List<AgentAction> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            out.add(finish(""));
            return out;
        }
        String s = raw.replace("```json", "").replace("```", "").trim();
        int i = 0;
        while ((i = s.indexOf('{', i)) >= 0) {
            // 每个 JSON 段从第一个 { 配平截断，尾巴丢弃
            String body = repairJson(s.substring(i));
            if (body.isEmpty()) break;
            try {
                out.add(fromJson(JsonParser.parseString(body).getAsJsonObject()));
            } catch (IllegalArgumentException e) {
                // 【P0-J3 修复3 前置】几何/坐标错误统一加"几何校验失败"前缀走独立计数器
                out.add(error("build_plan 几何校验失败：" + e.getMessage()));
            } catch (Exception e) {
                // JsonParser 解析失败抛 com.google.gson.JsonSyntaxException——该异常类在 Loom 编译
                // classpath 上不可见（javac 找不到符号，运行时实例存在），统一按 Exception 处理，
                // 交给 diagnose 做括号配平诊断（能照着改，而不是"line 8 column 5 path $"让模型猜）
                out.add(error(diagnose(raw, e)));
            }
            i += body.length();
        }
        if (out.isEmpty()) {
            // 没有任何 JSON：整条作为 finish 的回复（闲聊场景）
            out.add(finish(s));
        }
        return out;
    }

    /** 从单个 JSON 对象构造动作（parse/parseAll 共用）。 */
    private static AgentAction fromJson(JsonObject json) {
        // 【修C】兼容两种键名：原生 "action"，以及被 tools 训练过的模型在无 tools 时
        // 天然吐的 {"name":"build_plan","args":{...}}（OpenAI function calling 风格）。
        // 旧实现只认 "action"，模型输出 name 格式时默认 action="finish" → 5 个动作全丢，
        // FINISH 被误捞成 reply=空 → 兜底"完成。"（74 秒假成功事故的解析侧根因）
        String action = str(json, "action", str(json, "name", "finish"));
        JsonObject args = json.has("args") && json.get("args").isJsonObject()
                ? json.getAsJsonObject("args") : new JsonObject();
        return switch (action) {
            case "scan" -> parseScan(args);
            case "query" -> new AgentAction(Type.QUERY, null, 0, 0, 0, 0, null, null, null, null, null, null);
            case "recall" -> parseRecall(args);
            case "query_block" -> parseQueryBlock(args);
            case "query_building" -> parseQueryBuilding(args);
            case "command" -> parseCommand(args);
            // 【第2批】command 拆分参数化工具：give/set_time/set_weather/effect/kill_type/tp_self/tp_player/locate_structure
            // 各自带 schema，解析时拼成完整指令字符串。tp_player 必须真人确认（confirmRequired=true）
            case "give" -> parseParamCommand(args, "give", "give @s %s %d");
            case "set_time" -> parseParamCommand(args, "set_time", "time set %s");
            case "set_weather" -> parseParamCommand(args, "set_weather", "weather %s");
            case "effect" -> parseParamCommand(args, "effect", "effect give @s %s %d %d");
            case "kill_type" -> parseParamCommand(args, "kill_type", "kill @e[type=%s,distance=..%d]");
            case "tp_self" -> parseParamCommand(args, "tp_self", "tp @s %d %d %d");
            case "tp_player" -> parseTpPlayer(args);
            // 【locate_structure】定位最近结构（村庄/要塞/海底神殿等）：
            // 枚举参数限定结构类型，映射成 locate structure 指令（不直接放开 command 的 locate）
            case "locate_structure" -> parseLocateStructure(args);
            case "place" -> parsePlace(args);
            case "build_plan" -> parseBuildPlan(args);
            case "walk" -> parseWalk(args);
            case "plan" -> parsePlan(args);
            case "verify_path" -> parseVerifyPath(args);
            // 【v21.7】开门/关门：AI 走到门前打开门通行（而不是把门替换掉），走完关门
            case "open_door" -> parseDoor(args, true);
            case "close_door" -> parseDoor(args, false);
            // 【v21.7】通用交互：门/活板门/栅栏门/拉杆/按钮/箱子等
            case "interact" -> parseInteract(args);
            // 【Task 4】agent-runtime 扩展：目标/技能/等待/说话 7 个新动作（SPEAK 复用 reply 字段）
            case "set_goal" -> parseSetGoal(args);
            case "cancel_goal" -> parseCancelGoal(args);
            case "start_skill" -> parseStartSkill(args);
            case "stop_skill" -> parseStopSkill(args);
            case "wait" -> parseWait(args);
            case "wait_until" -> parseWaitUntil(args);
            case "speak" -> parseSpeak(args);
            // 【Cognition】认知策略：长期任务的大脑思考节奏
            case "set_cognition" -> parseSetCognition(args);
            case "schedule_think" -> parseScheduleThink(args);
            // 【长期目标语义】complete_goal：显式结束长期目标（区别于 finish 只结束本轮思考）
            case "complete_goal" -> parseCompleteGoal(args);
            // 【Fast Path 退场】pause_goal：暂停当前目标；resume_wait：恢复等待中的目标
            case "pause_goal" -> new AgentAction(Type.PAUSE_GOAL, null, 0, 0, 0, 0, null, null, null, null, null, null);
            case "resume_wait" -> new AgentAction(Type.RESUME_WAIT, null, 0, 0, 0, 0, null, null, null, null, null, null);
            case "relationship" -> parseRelationship(args);
            case "social_interaction" -> parseSocialInteraction(args);
            default -> finish(str(args, "reply", str(json, "thought", "")));
        };
    }

    /**
     * 【P0-J1 修复1】括号配平截断：从第一个 {@code {} 扫到配平的闭合符为止，把后面的尾巴全部丢弃。
     *
     * <p>LLM 生成长 JSON（尤其 build_plan 的 steps 数组）时经常在结尾多打/多贴一个字符，
     * 严格解析会整份拒绝。此函数是容错层，不改变语义——只去掉配平点之后的内容。
     * 字符串内的引号与转义会被跳过，不会把字符串值里的括号算进深度。
     */
    private static String repairJson(String s) {
        int start = s.indexOf('{');
        if (start < 0) return s;
        int depth = 0;
        boolean inStr = false;
        char prev = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == '"' && prev != '\\') inStr = false;
            } else if (c == '"') {
                inStr = true;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                if (--depth == 0) return s.substring(start, i + 1);
            }
            prev = c;
        }
        return s.substring(start);
    }

    /**
     * 【P0-J2 修复2】括号配平诊断：数出 {@code {} 与 {@code []} 的差值，给出能照着改的错误信息。
     * 模型拿到"line 8 column 5 path $"猜四次都猜不中；拿到「你多了 1 个 }，你写成了 ]}}}」第二次就能改对。
     */
    private static String diagnose(String raw, Exception e) {
        if (raw == null) return "JSON 语法错误：" + e.getMessage();
        int b = countChar(raw, '{') - countChar(raw, '}');
        int k = countChar(raw, '[') - countChar(raw, ']');
        if (b < 0) {
            return "你的 JSON 多了 " + (-b) + " 个右花括号 }。build_plan 正确结尾是 ]}} "
                    + "（数组的 ]、args 的 }、根对象的 }）。你写成了 " + tail(raw, 6) + "。";
        }
        if (b > 0) return "你的 JSON 少了 " + b + " 个右花括号 }。";
        if (k != 0) return "方括号 [] 不配平，差 " + k + " 个。";
        return "JSON 语法错误：" + e.getMessage();
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) n++;
        }
        return n;
    }

    private static String tail(String s, int n) {
        return s.length() <= n ? s : "…" + s.substring(s.length() - n);
    }

    /** 解析 query_block 动作：查询方块百科知识。格式：{"block_id":"oak_door"} */
    private static AgentAction parseQueryBlock(JsonObject args) {
        String blockId = str(args, "block_id", "");
        if (blockId.isEmpty()) return error("query_block 缺少 block_id 参数");
        return new AgentAction(Type.QUERY_BLOCK, null, 0, 0, 0, 0, null, null, null, null, blockId, null);
    }

    /** 检索可持久化情景记忆；参数保持结构化原貌，由记忆层统一解析。 */
    private static AgentAction parseRecall(JsonObject args) {
        AgentAction out = new AgentAction(Type.RECALL, null, 0, 0, 0, 0,
                null, null, null, null, null, null);
        out.recallArgs = args == null ? new JsonObject() : args.deepCopy();
        return out;
    }

    /**
     * 解析 query_building 动作：查询建筑教程知识库。
     * 格式：{"building_id":"stairwell"} 或 {"building_id":"spiral_mining"}
     * 复用 queryBlockId 字段存 building_id（语义扩展，避免增加构造函数参数）。
     */
    private static AgentAction parseQueryBuilding(JsonObject args) {
        String buildingId = str(args, "building_id", "");
        if (buildingId.isEmpty()) return error("query_building 缺少 building_id 参数");
        return new AgentAction(Type.QUERY_BUILDING, null, 0, 0, 0, 0, null, null, null, null, buildingId, null);
    }

    /**
     * 解析 command 动作：执行 Minecraft 指令。
     * 格式：{"cmd":"give @s diamond 64"} 或 {"cmd":"time set day"}
     * 指令不带开头的 /（框架自动处理）。复用 queryBlockId 字段存指令内容。
     * 安全限制：在执行层过滤危险指令（op、deop、stop 等）。
     */
    private static AgentAction parseCommand(JsonObject args) {
        String cmd = str(args, "cmd", "");
        if (cmd.isEmpty()) return error("command 缺少 cmd 参数");
        // 去掉开头的 /（LLM 可能带也可能不带）
        if (cmd.startsWith("/")) cmd = cmd.substring(1).trim();
        return new AgentAction(Type.COMMAND, null, 0, 0, 0, 0, null, null, null, null, cmd, null);
    }

    /**
     * 【第2批】解析参数化命令工具（give/set_time/set_weather/effect/kill_type/tp_self）。
     *
     * <p>参数按工具 schema 严格校验，拼成完整指令字符串传给执行层（白名单仍兜底）。
     * 由 fromToolCalls 或散文 JSON 解析统一走这里，schema 的 enum/required 天然减少格式错误。
     *
     * @param args    工具参数
     * @param tool    工具名（日志用）
     * @param pattern 指令模板，%s 字符串 / %d 整数占位（按工具 schema 顺序）
     */
    private static AgentAction parseParamCommand(JsonObject args, String tool, String pattern) {
        // 按工具名提取参数并拼装指令。所有参数从 args 读取，缺省时报错让模型补。
        return switch (tool) {
            case "give" -> {
                String item = str(args, "item", "");
                int count = intOr(args, "count", 1);
                if (item.isEmpty()) yield error("give 缺少 item 参数（物品 ID，如 diamond）");
                if (count < 1 || count > 64) yield error("give count 必须是 1~64，当前=" + count);
                yield paramCommand("give @s " + item + " " + count, false);
            }
            case "set_time" -> {
                String t = str(args, "time", "");
                if (!t.equals("day") && !t.equals("night")) {
                    yield error("set_time 的 time 只能是 day 或 night，当前=" + (t.isEmpty() ? "(空)" : t));
                }
                yield paramCommand("time set " + t, false);
            }
            case "set_weather" -> {
                String w = str(args, "weather", "");
                if (!w.equals("clear") && !w.equals("rain") && !w.equals("thunder")) {
                    yield error("set_weather 的 weather 只能是 clear/rain/thunder，当前=" + (w.isEmpty() ? "(空)" : w));
                }
                yield paramCommand("weather " + w, false);
            }
            case "effect" -> {
                String eff = str(args, "effect", "");
                int sec = intOr(args, "seconds", 30);
                int amp = intOr(args, "amplifier", 1);
                if (eff.isEmpty()) yield error("effect 缺少 effect 参数（效果 ID，如 speed）");
                if (sec < 1 || sec > 600) yield error("effect seconds 必须是 1~600，当前=" + sec);
                yield paramCommand("effect give @s " + eff + " " + sec + " " + amp, false);
            }
            case "kill_type" -> {
                String type = str(args, "type", "");
                int dist = intOr(args, "distance", 40);
                if (type.isEmpty()) yield error("kill_type 缺少 type 参数（怪物英文 ID，如 zombie）");
                if (dist < 1 || dist > 64) yield error("kill_type distance 必须是 1~64，当前=" + dist);
                yield paramCommand("kill @e[type=" + type + ",distance=.." + dist + "]", false);
            }
            case "tp_self" -> {
                int x = intOr(args, "x", Integer.MIN_VALUE);
                int y = intOr(args, "y", Integer.MIN_VALUE);
                int z = intOr(args, "z", Integer.MIN_VALUE);
                if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
                    yield error("tp_self 缺少 x/y/z 坐标");
                }
                // tp_self 传送【当前玩家自己的沙包】到坐标（执行期绑定主人沙包 UUID，避免多人误传他人沙包）
                yield paramCommand("tp " + CommandDispatcher.SELF_COMPANION_TARGET + " " + x + " " + y + " " + z, false);
            }
            default -> error("未知参数化工具: " + tool);
        };
    }

    /**
     * 【第2批】解析 tp_player 工具：传送【玩家】到指定坐标。
     * 会打断玩家操作，必须真人确认后才执行（confirmRequired=true，执行层走 ConfirmationManager）。
     */
    private static AgentAction parseTpPlayer(JsonObject args) {
        int x = intOr(args, "x", Integer.MIN_VALUE);
        int y = intOr(args, "y", Integer.MIN_VALUE);
        int z = intOr(args, "z", Integer.MIN_VALUE);
        if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
            return error("tp_player 缺少 x/y/z 坐标");
        }
        return paramCommand("tp @s " + x + " " + y + " " + z, true);
    }

    /**
     * 【locate_structure】解析定位结构工具：按枚举参数映射成 {@code locate structure} 指令。
     *
     * <p>设计动机：{@code locate} 本身是安全的只读指令，但若直接加进 command 白名单，
     * LLM 就能往 {@code locate} 后面塞任意结构/生物群系参数（虽然无害，但违背参数化路线，
     * 且容易生成非法结构 ID 浪费一轮）。这里用 schema enum 把结构类型锁死，
     * 执行层（executeCommand）再用同一集合做正向校验，command 直发 locate 一律拦截——
     * 定位结构只有本工具一条通道。多子结构的类型用 {@code #} 标签定位最近任意一种
     * （如 village → #minecraft:village 覆盖 5 种村庄，mineshaft → #minecraft:mineshaft）。
     */
    private static AgentAction parseLocateStructure(JsonObject args) {
        String structure = str(args, "structure", "");
        String cmd = switch (structure) {
            case "village" -> "locate structure #minecraft:village";
            case "mineshaft" -> "locate structure #minecraft:mineshaft";
            case "ruined_portal" -> "locate structure #minecraft:ruined_portal";
            case "stronghold" -> "locate structure minecraft:stronghold";
            case "monument" -> "locate structure minecraft:monument";
            case "mansion" -> "locate structure minecraft:mansion";
            case "ancient_city" -> "locate structure minecraft:ancient_city";
            case "trial_chambers" -> "locate structure minecraft:trial_chambers";
            default -> null; // 未知结构：进 error 分支
        };
        if (cmd == null) {
            return error("locate_structure 的 structure 只能是 village/stronghold/monument/mansion/"
                    + "ancient_city/trial_chambers/mineshaft/ruined_portal，当前="
                    + (structure.isEmpty() ? "(空)" : structure));
        }
        // 只读定位，无需玩家确认
        return paramCommand(cmd, false);
    }

    private static AgentAction parseScan(JsonObject args) {
        int radius = intOr(args, "radius", 8);
        return new AgentAction(Type.SCAN, null,
                intOr(args, "x", 0), intOr(args, "y", 0), intOr(args, "z", 0),
                radius, null, null, null, null, null, null);
    }

    /**
     * 【v21.7】解析开门/关门动作：对指定坐标的门方块切换 open 状态。
     * AI 走到门前 open_door 通行、走完 close_door，不再"把门替换掉"。
     */
    private static AgentAction parseDoor(JsonObject args, boolean open) {
        int x = intOr(args, "x", Integer.MIN_VALUE);
        int y = intOr(args, "y", Integer.MIN_VALUE);
        int z = intOr(args, "z", Integer.MIN_VALUE);
        if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
            return error((open ? "open_door" : "close_door") + " 缺少 x/y/z 坐标（门的方块坐标）");
        }
        return new AgentAction(open ? Type.OPEN_DOOR : Type.CLOSE_DOOR, null,
                x, y, z, 0, null, null, null, null, null, null);
    }

    /**
     * 【v21.7】解析通用交互动作：interact{x,y,z}。
     * 框架按目标方块类型自动处理：门/活板门/栅栏门切换开合、拉杆切换、按钮按下（自动弹回）、
     * 箱子等容器读取内容。不要求 action 参数——方块类型决定行为。
     */
    private static AgentAction parseInteract(JsonObject args) {
        int x = intOr(args, "x", Integer.MIN_VALUE);
        int y = intOr(args, "y", Integer.MIN_VALUE);
        int z = intOr(args, "z", Integer.MIN_VALUE);
        if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
            return error("interact 缺少 x/y/z 坐标（目标方块的坐标）");
        }
        return new AgentAction(Type.INTERACT, null,
                x, y, z, 0, null, null, null, null, null, null);
    }

    /**
     * 【Task 4】解析 set_goal 动作：设置当前长时任务目标（agent-runtime）。
     * 格式：{"type":"follow","params":{...}}。type 必填，params 可选对象（附加目标参数）。
     * 缺 type 返回 error 动作（不崩溃）。
     */
    private static AgentAction parseSetGoal(JsonObject args) {
        String type = str(args, "type", "");
        if (type.isEmpty()) return error("set_goal 必须传 type，如 follow/build/mine_assist");
        AgentAction a = new AgentAction(Type.SET_GOAL, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.goalType = type;
        if (args.has("params") && args.get("params").isJsonObject()) {
            a.goalParams = args.getAsJsonObject("params");
        }
        return a;
    }

    /** 【Task 4】解析 cancel_goal 动作：彻底取消并清理当前任务目标。格式：{}（无参数） */
    private static AgentAction parseCancelGoal(JsonObject args) {
        return new AgentAction(Type.CANCEL_GOAL, null, 0, 0, 0, 0, null, null, null, null, null, null);
    }

    /** 【Task 4】解析 start_skill 动作：启动技能（如 torch_place 自动插火把）。格式：{"skill":"torch_place"} */
    private static AgentAction parseStartSkill(JsonObject args) {
        String skill = str(args, "skill", "");
        if (skill.isEmpty()) return error("start_skill 必须传 skill，如 torch_place");
        AgentAction a = new AgentAction(Type.START_SKILL, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.skillId = skill;
        return a;
    }

    /** 【Task 4】解析 stop_skill 动作：停止正在运行的技能。格式：{"skill":"torch_place"} */
    private static AgentAction parseStopSkill(JsonObject args) {
        String skill = str(args, "skill", "");
        if (skill.isEmpty()) return error("stop_skill 必须传 skill，如 torch_place");
        AgentAction a = new AgentAction(Type.STOP_SKILL, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.skillId = skill;
        return a;
    }

    /**
     * 【Task 4】解析 wait 动作：原地等待指定秒数（同步等待）。
     * 格式：{"seconds":5,"reason":"等玩家"}。seconds 缺省默认 5，显式传 <1 视为非法返回 error。
     */
    private static AgentAction parseWait(JsonObject args) {
        int seconds = intOr(args, "seconds", 5);
        if (seconds < 1) return error("wait 的 seconds 必须 >=1，当前=" + seconds);
        AgentAction a = new AgentAction(Type.WAIT, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.waitSeconds = seconds;
        return a;
    }

    /**
     * 【Task 4】解析 wait_until 动作：等待条件满足或超时。
     * 格式：{"condition":"player_distance>5","timeout":30}。condition 必填，timeout 缺省默认 30 秒。
     */
    private static AgentAction parseWaitUntil(JsonObject args) {
        String condition = str(args, "condition", "");
        if (condition.isEmpty()) return error("wait_until 必须传 condition，如 player_distance>5");
        AgentAction a = new AgentAction(Type.WAIT_UNTIL, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.waitCondition = condition;
        a.waitTimeout = intOr(args, "timeout", 30);
        return a;
    }

    /**
     * 【Task 4】解析 speak 动作：直接对玩家说话（不结束任务）。
     * 格式：{"text":"对玩家说的话"}。text 必填，内容复用 reply 字段（与 FINISH 类似的"直接回复"）。
     */
    private static AgentAction parseSpeak(JsonObject args) {
        String text = str(args, "text", "");
        if (text.isEmpty()) return error("speak 必须传 text，对玩家说的话");
        return new AgentAction(Type.SPEAK, text, 0, 0, 0, 0, null, null, null, null, null, null);
    }

    /**
     * 【Cognition】解析 set_cognition 动作：设置当前目标的认知策略。
     * 格式：{"mode":"adaptive","min_interval":8,"max_interval":30,"next_after":12}。
     * mode 必填（local/event/adaptive/active）；interval/next_after 可选（0=默认）。
     * Runtime 会对 mode 与区间做强制校正（开放式目标不允许 LOCAL/EVENT）。
     */
    private static AgentAction parseSetCognition(JsonObject args) {
        String mode = str(args, "mode", "");
        if (mode.isBlank()) return error("set_cognition 必须传 mode（local/event/adaptive/active）");
        AgentAction a = new AgentAction(Type.SET_COGNITION, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.cognitionMode = mode.trim();
        a.cognitionMin = intOr(args, "min_interval", 0);
        a.cognitionMax = intOr(args, "max_interval", 0);
        a.cognitionNextAfter = intOr(args, "next_after", 0);
        return a;
    }

    /**
     * 【Cognition】解析 schedule_think 动作：预约"下次醒来"（不改变策略本身）。
     * 格式：{"after":12}。after 必填（秒，>0），由 CognitionPolicy 按 mode clamp。
     */
    private static AgentAction parseScheduleThink(JsonObject args) {
        int after = intOr(args, "after", 0);
        if (after <= 0) return error("schedule_think 必须传 after（秒，>0）");
        AgentAction a = new AgentAction(Type.SCHEDULE_THINK, null, 0, 0, 0, 0, null, null, null, null, null, null);
        a.thinkAfterSec = after;
        return a;
    }

    /**
     * 【长期目标语义】解析 complete_goal 动作：显式结束当前长期目标。
     * 格式：{}（无参数）。与 finish 的关键区别：finish 只结束"本轮思考"，goal 保持 RUNNING 继续常驻；
     * complete_goal 才真正把 goal 置为 COMPLETED（触发 GOAL_DONE 收尾闭环）。
     * 【r7】不带 reply：最后一句由 GOAL_DONE 唤醒的 Brain 自然说，避免"complete_goal 说一遍
     * + GOAL_DONE 又总结一遍"双口水。
     */
    private static AgentAction parseCompleteGoal(JsonObject args) {
        return new AgentAction(Type.COMPLETE_GOAL, null, 0, 0, 0, 0, null, null, null, null, null, null);
    }

    /** 关系状态工具。关系变更由 Runtime 再校验前台来源与多回合门槛。 */
    private static AgentAction parseRelationship(JsonObject args) {
        String action = str(args, "action", "").trim().toLowerCase();
        if (!action.equals("pursue_partner") && !action.equals("accept_partner")
                && !action.equals("end_partner") && !action.equals("update_names")
                && !action.equals("update_interaction_settings")) {
            return error("relationship.action 必须是 pursue_partner/accept_partner/end_partner/update_names/update_interaction_settings");
        }
        AgentAction a = new AgentAction(Type.RELATIONSHIP, null, 0, 0, 0, 0,
                null, null, null, null, null, null);
        a.relationshipAction = action;
        a.playerNickname = args.has("player_nickname") && !args.get("player_nickname").isJsonNull()
                ? args.get("player_nickname").getAsString() : null;
        a.companionNickname = args.has("companion_nickname") && !args.get("companion_nickname").isJsonNull()
                ? args.get("companion_nickname").getAsString() : null;
        a.interactionPolicy = args.has("interaction_policy") && !args.get("interaction_policy").isJsonNull()
                ? args.get("interaction_policy").getAsString() : null;
        a.initiativeLevel = args.has("initiative") && !args.get("initiative").isJsonNull()
                ? args.get("initiative").getAsString() : null;
        return a;
    }

    private static AgentAction parseSocialInteraction(JsonObject args) {
        String action = str(args, "action", "").trim().toLowerCase();
        if (!action.equals("hold_hand") && !action.equals("release_hand")
                && !action.equals("hug") && !action.equals("kiss")
                && !action.equals("cancel_interaction")) {
            return error("social_interaction.action 必须是 hold_hand/release_hand/hug/kiss/cancel_interaction");
        }
        AgentAction a = new AgentAction(Type.SOCIAL_INTERACTION, null, 0, 0, 0, 0,
                null, null, null, null, null, null);
        a.socialInteractionAction = action;
        return a;
    }

    /**
     * 解析 walk 动作：走向指定位置。
     *
     * <p>支持两种模式：
     * <ul>
     *   <li><b>坐标模式</b>（默认）：{"x":10,"y":0,"z":5}，AI 走向世界坐标 (x,y,z)。</li>
     *   <li><b>楼层模式</b>（语义化）：{"floor":2}，AI 前往2楼。框架从建筑记忆查询
     *       楼板Y坐标，X/Z 用玩家当前位置（同层移动）。
     *       也可 {"floor":2,"x":100,"z":-50} 指定楼层+XZ坐标。</li>
     * </ul>
     *
     * <p>floor 参数优先于 y 参数：若指定 floor，则 y 被忽略，由记忆中的楼层Y决定。
     */
    private static AgentAction parseWalk(JsonObject args) {
        Integer floor = null;
        if (args.has("floor") && args.get("floor").isJsonPrimitive()) {
            try {
                floor = args.get("floor").getAsInt();
            } catch (Exception ignored) {}
        }
        // floor 模式：y 用 0 占位（执行层会从记忆查询真实楼层Y）
        int y = floor != null ? 0 : intOr(args, "y", 0);
        // 【W-4】用 has() 而非"0 当哨兵"判断 x/z 是否显式提供
        boolean hasX = args.has("x") && args.get("x").isJsonPrimitive();
        boolean hasZ = args.has("z") && args.get("z").isJsonPrimitive();
        return new AgentAction(Type.WALK, null,
                intOr(args, "x", 0), y, intOr(args, "z", 0),
                0, null, null, null, null, null, null, floor, null, hasX, hasZ, false);
    }

    /**
     * 【L3-1】解析 verify_path 动作：检查两层楼板间的 3D 可达性。
     *
     * <p>支持两种参数模式：
     * <ul>
     *   <li>楼层模式：{"from_floor":1,"to_floor":2}，Y 从建筑记忆查询</li>
     *   <li>坐标模式：{"from_x":..,"from_y":..,"from_z":..,"to_x":..,"to_y":..,"to_z":..}</li>
     * </ul>
     * 执行层跑 3D BFS，返回断点坐标 + 修复建议（不是简单"失败"）。
     */
    private static AgentAction parseVerifyPath(JsonObject args) {
        // 【L3-1】verify_path：fromFloor→floor 字段，toFloor→queryBlockId(字符串)，
        // from 坐标→x/y/z，to 坐标→offsets(单个 int[])。执行层据此跑 BFS。
        Integer fromFloor = null, toFloor = null;
        try { if (args.has("from_floor")) fromFloor = args.get("from_floor").getAsInt(); } catch (Exception ignored) {}
        try { if (args.has("to_floor")) toFloor = args.get("to_floor").getAsInt(); } catch (Exception ignored) {}
        int fromX = intOr(args, "from_x", 0);
        int fromY = intOr(args, "from_y", 0);
        int fromZ = intOr(args, "from_z", 0);
        int toX = intOr(args, "to_x", 0);
        int toY = intOr(args, "to_y", 0);
        int toZ = intOr(args, "to_z", 0);
        List<int[]> toOffset = new ArrayList<>();
        toOffset.add(new int[]{toX, toY, toZ});
        return new AgentAction(Type.VERIFY_PATH, null,
                fromX, fromY, fromZ, 0, toOffset, null, null, null,
                toFloor == null ? null : String.valueOf(toFloor), null,
                fromFloor, null, true, true, false);
    }

    /**
     * 解析 plan 动作：LLM 规划任务 todo 列表。
     * 格式：{"todos":["步骤1","步骤2",...]} 或 {"todos":[]}（清空 todo）。
     *
     * <p><b>关键</b>：空数组是合法清空语义（提示词要求 AI 全部完成后用
     * plan{"todos":[]} 清空才能 finish），不能当错误拒绝！
     * 只有 todos 字段缺失或不是数组才是格式错误。
     */
    private static AgentAction parsePlan(JsonObject args) {
        List<String> todos = new ArrayList<>();
        if (args.has("todos")) {
            if (!args.get("todos").isJsonArray()) {
                return error("plan 动作的 todos 必须是数组，如 {\"todos\":[\"步骤1\"]} 或 {\"todos\":[]}（清空）");
            }
            for (JsonElement e : args.getAsJsonArray("todos")) {
                try { todos.add(e.getAsString()); } catch (Exception ignored) {}
            }
        } else {
            return error("plan 动作缺少 todos 参数，如 {\"todos\":[\"步骤1\"]} 或 {\"todos\":[]}（清空）");
        }
        return new AgentAction(Type.PLAN, null, 0, 0, 0, 0, null, null, null, todos, null, null);
    }

    /**
     * 解析 place 动作。容错：blocks 缺失或格式错误时返回 error 而非崩溃。
     */
    private static AgentAction parsePlace(JsonObject args) {
        List<int[]> offsets = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        java.util.List<String> warns = ShapeExpander.parseBlocksArray(args, offsets, ids);
        if (offsets.isEmpty()) {
            return error("place 动作的 blocks 为空或格式错误");
        }
        AgentAction action = new AgentAction(Type.PLACE, null, 0, 0, 0, 0, offsets, ids, null, null, null, null);
        // 【v22·软扫描】手写楼梯连跑 facing 不符等警告以 system 角色喂回模型（不阻塞放置）
        if (!warns.isEmpty()) {
            action = action.withWarning(String.join("\n", warns));
        }
        return action;
    }

    /**
     * 解析 build_plan 动作：包含多个建造步骤。
     *
     * <p>每个 step 支持两种写法（可混用，框架合并）：
     * <ul>
     *   <li><b>shape 指令</b>（推荐，token 极少）：
     *       {@code {"name":"地基","shape":"fill","x1":0,"y1":0,"z1":0,"x2":14,"y2":0,"z2":14,"id":"stone_bricks"}}
     *       <ul>
     *         <li><b>fill</b>：实心长方体填充（适合地基、楼板、屋顶）</li>
     *         <li><b>wall</b>：空心墙体（只画 4 个侧面，不画顶底，适合楼层墙壁）</li>
     *         <li><b>box</b>：空心外壳（6 个面，适合整栋建筑外框）</li>
     *       </ul>
     *       一个 25×25 地基只需 1 个 fill 指令，无需列出 625 个坐标。</li>
     *   <li><b>blocks 数组</b>（精细控制，适合门窗、楼梯、装饰）：
     *       {@code {"name":"门窗","blocks":[[dx,dy,dz,"id"],...]}}</li>
     * </ul>
     */
    private static AgentAction parseBuildPlan(JsonObject args) {
        if (!args.has("steps") || !args.get("steps").isJsonArray()) {
            return error("build_plan 缺少 steps 数组");
        }
        List<BuildStep> steps = new ArrayList<>();
        // 【第1批·几何校验增量化】失败 step 记录 {step_index, error_code, hint}，
        // 通过的步骤照常执行，不再整份拒绝。模型只需补失败项（patch_steps）
        List<String> stepErrors = new ArrayList<>();
        // 【P1-E】收集警告（不拒绝执行，仅提示 LLM）——分次建造等合法场景不能杀整份计划
        List<String> stepWarnings = new ArrayList<>();
        // 【E4 交叉校验】收集 floor 洞口矩形和 spiral 起点，循环结束后做跨 step 一致性校验
        // 【P1-E】洞/楼梯都带 Y：只有 Y 落在螺旋楼梯高度范围 [y, y+height] 内的洞口才算覆盖，
        // 否则 5 层楼里"任何一层开洞"都会让 1 楼楼梯误判通过（上层实心楼板照样撞头）
        java.util.List<int[]> floorHoles = new ArrayList<>(); // {minX, minZ, maxX, maxZ, y1}
        java.util.List<int[]> spiralOrigins = new ArrayList<>(); // {x, z, y, height}
        // 【L1-5】门入口 reserved volume 收集 + 楼梯/梯子起点收集，循环后做交叉校验
        // 门 reserved: {x, y, facing} —— 门占 (x,y,y+1)，内侧沿 -facing 2 格、外侧 +facing 1 格禁放
        java.util.List<int[]> doorReserved = new ArrayList<>();
        // 楼梯/梯子起点: {x, y, z, type} type=1 stairs, 2 ladder, 3 spiral
        java.util.List<int[]> circStarts = new ArrayList<>();
        int stepIdx = 0; // 【第1批】step 在 steps 数组中的真实位置（1-based，patch_steps 用它定位）
        for (JsonElement stepElem : args.getAsJsonArray("steps")) {
            stepIdx++;
            if (!stepElem.isJsonObject()) continue;
            JsonObject stepObj = stepElem.getAsJsonObject();
            String name = str(stepObj, "name", "未命名步骤");
            // 【E4】收集元数据（不依赖展开是否成功）
            String shape = str(stepObj, "shape", "");
            if (shape.equals("floor")) {
                int hx1 = intOr(stepObj, "hx1", Integer.MIN_VALUE);
                int hz1 = intOr(stepObj, "hz1", Integer.MIN_VALUE);
                int hx2 = intOr(stepObj, "hx2", Integer.MIN_VALUE);
                int hz2 = intOr(stepObj, "hz2", Integer.MIN_VALUE);
                int fy = intOr(stepObj, "y1", Integer.MIN_VALUE);
                if (hx1 != Integer.MIN_VALUE && hz1 != Integer.MIN_VALUE
                        && hx2 != Integer.MIN_VALUE && hz2 != Integer.MIN_VALUE) {
                    floorHoles.add(new int[]{Math.min(hx1, hx2), Math.min(hz1, hz2),
                            Math.max(hx1, hx2), Math.max(hz1, hz2), fy});
                }
            } else if (shape.equals("spiral")) {
                spiralOrigins.add(new int[]{intOr(stepObj, "x", 0), intOr(stepObj, "z", 0),
                        intOr(stepObj, "y", 0), intOr(stepObj, "height", 0)});
            } else if (shape.equals("stairwell")
                    && "spiral".equals(str(stepObj, "style", "spiral"))) {
                // 【v21.1】stairwell(style=spiral) 也纳入螺旋楼梯洞口交叉校验（E4）：
                // 旧逻辑只收集 shape=spiral，stairwell 螺旋楼梯绕过校验——楼板若是实心的
                // （fill/floor 没留 2×2 洞），楼梯嵌进楼板、第 1 级埋在楼板下，走不上去
                // （20 步打满事故的帮凶之一）。现在它和 shape=spiral 一样要求 floor 留 2×2 洞口。
                int stFromY = intOr(stepObj, "from_y", 0);
                int stToY = intOr(stepObj, "to_y", stFromY + 5);
                spiralOrigins.add(new int[]{intOr(stepObj, "x1", 0), intOr(stepObj, "z1", 0),
                        stFromY + 1, stToY - stFromY});
            }
            // 【L1-5】收集门 reserved volume 与楼梯/梯子起点
            if (shape.equals("door")) {
                String df = str(stepObj, "facing", null);
                if (df != null) {
                    // 门是单点 shape，存 {x1, y1, z1, facingCode}
                    doorReserved.add(new int[]{intOr(stepObj, "x1", 0),
                            intOr(stepObj, "y1", 0), intOr(stepObj, "z1", 0),
                            ShapeExpander.facingCode(df)});
                }
            } else if (shape.equals("stairs") || shape.equals("ladder") || shape.equals("spiral")
                    || shape.equals("stairwell")) {
                // 【v21.1】stairwell 一并收集起点（第一级 = from_y+1），参与门净空校验：
                // 旧逻辑漏掉 stairwell，楼梯起点挡门（挡内侧/外侧净空区）无人拦截
                int t;
                int sx, sz, sy;
                if (shape.equals("stairs")) {
                    t = 1;
                    sx = intOr(stepObj, "x1", 0); sz = intOr(stepObj, "z1", 0); sy = intOr(stepObj, "y1", 0);
                } else if (shape.equals("ladder")) {
                    t = 2;
                    sx = intOr(stepObj, "x1", 0); sz = intOr(stepObj, "z1", 0); sy = intOr(stepObj, "y1", 0);
                } else if (shape.equals("spiral")) {
                    t = 3;
                    sx = intOr(stepObj, "x", 0); sz = intOr(stepObj, "z", 0); sy = intOr(stepObj, "y", 0);
                } else {
                    t = 3;
                    sx = intOr(stepObj, "x1", 0); sz = intOr(stepObj, "z1", 0);
                    sy = intOr(stepObj, "from_y", 0) + 1;
                }
                circStarts.add(new int[]{sx, sy, sz, t});
            }
            List<int[]> offsets = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            // air 收集器：与实体方块分开，避免顺序性 bug（实体方块优先于 air）
            List<int[]> airOffsets = new ArrayList<>();
            List<String> airIds = new ArrayList<>();
            try {
                ShapeExpander.expandShape(stepObj, offsets, ids, airOffsets, airIds);
            } catch (IllegalArgumentException ex) {
                // 【第1批·增量】几何校验失败：该 step 不执行，记录 {step_index, error_code, hint}。
                // 不再整份拒绝——通过步骤照常执行，模型只需 patch 失败项
                String code = ShapeExpander.geomErrorCode(ex.getMessage());
                stepErrors.add("step" + stepIdx + "(" + name + ") [E_" + code + "] " + ex.getMessage());
                continue; // 跳过本 step 的 blocks 数组（它依附于失败的 shape 上下文）
            }
            ShapeExpander.parseBlocksArray(stepObj, offsets, ids).forEach(stepWarnings::add);
            // air 在实体方块之后追加，preparePlace 阶段会做去重（实体优先）
            if (!airOffsets.isEmpty()) {
                offsets.addAll(airOffsets);
                ids.addAll(airIds);
            }
            if (!offsets.isEmpty()) {
                steps.add(new BuildStep(name, offsets, ids));
            }
        }
        // 【E4】spiral 与 floor 洞口交叉校验：同一个 plan 里有 spiral 就必须有覆盖它的洞口，
        // 否则螺旋楼梯会嵌进楼板（每层留掉落洞或楼梯被楼板顶住）
        if (!spiralOrigins.isEmpty()) {
            // 【P1-F】洞口尺寸强制：任何覆盖了 spiral 2×2 footprint 的洞口必须【精确 2×2】。
            // expandShape 的 ">3×3 拒绝" 会同时放行 2×2 和 3×3，AI 若给 spiral 开 3×3，
            // 楼板上会留一圈 1 格宽掉落缝——这里按"是否覆盖 spiral"收紧到 2×2
            // 【P2-N1】必须带 Y 重叠条件：同一竖井里"低层 spiral + 高层直线(3×3)"是合法设计，
            // 3×3 洞口在 Y 上不覆盖 spiral 的高度范围时不得误判
            for (int[] h : floorHoles) {
                int hw = h[2] - h[0] + 1, hd = h[3] - h[1] + 1;
                if (hw != 2 || hd != 2) {
                    for (int[] sp : spiralOrigins) {
                        boolean yOverlap = h[4] == Integer.MIN_VALUE
                                || (sp[2] <= h[4] && h[4] <= sp[2] + sp[3]);
                        if (yOverlap && h[0] <= sp[0] && h[2] >= sp[0] + 1
                                && h[1] <= sp[1] && h[3] >= sp[1] + 1) {
                            stepErrors.add("[floor] 洞口 " + hw + "×" + hd + " 覆盖了 spiral 螺旋楼梯"
                                    + "（2×2 footprint），必须精确 2×2（hx/hz 各跨 2 格）——"
                                    + "开 3×3 会在楼板上留一圈 1 格宽掉落缝！"
                                    + "spiral 用 2×2；只有直线/L 型 stairs 才用 3×3。");
                            break;
                        }
                    }
                }
            }
            for (int[] sp : spiralOrigins) {
                int sx = sp[0], sz = sp[1], sy = sp[2], sHeight = sp[3];
                boolean covered = false;
                for (int[] h : floorHoles) {
                    int hx1 = h[0], hz1 = h[1], hx2 = h[2], hz2 = h[3], hy = h[4];
                    // spiral 2×2 占 (sx,sz)~(sx+1,sz+1)，必须整个落在洞口矩形内（XZ）
                    if (!(hx1 <= sx && hx2 >= sx + 1 && hz1 <= sz && hz2 >= sz + 1)) continue;
                    // 【P1-E】Y 配对：螺旋楼梯跨越 [sy, sy+sHeight]，只有位于该范围内的洞口才算覆盖。
                    // 否则 5 层楼里任何一层开洞都会让 1 楼楼梯误判通过，上层实心楼板照样撞头
                    if (hy == Integer.MIN_VALUE || (sy <= hy && hy <= sy + sHeight)) {
                        covered = true;
                        break;
                    }
                }
                if (!covered) {
                    if (floorHoles.isEmpty()) {
                        // 【P1-E】分次建造（上次已开洞、这次只发楼梯）时本次计划里没有 floor 洞口，
                        // 必然误报——降级为警告而非拒绝，避免整份计划被误杀
                        stepWarnings.add("[spiral] 本次计划里没有 floor 洞口，无法交叉校验楼梯覆盖"
                                + "（若洞口是上次建造的，忽略此警告；若是新建建筑，请先建 floor 留洞）");
                    } else {
                        stepErrors.add("[spiral] 螺旋楼梯起点 (" + sx + "," + sz + ") 的 2×2 footprint"
                                + " 没有被任何位于其高度范围 [y=" + sy + "~" + (sy + sHeight) + "] 的 floor 洞口覆盖"
                                + " ——楼梯会嵌进楼板/留掉落洞！"
                                + "请给该层 floor 的洞口加 hx/hz 使其覆盖 x[" + sx + "~" + (sx + 1) + "] z["
                                + sz + "~" + (sz + 1) + "]");
                    }
                }
            }
        }
        // 【L1-5】门入口 reserved volume 校验：楼梯/梯子起点距门 < 2 格 或 上行朝门 → 拒绝
        // 门 (dx,dy,dz) facing=D：内侧 -D 方向 2 格 × 高 2（dy,dy+1）绝对禁放，
        // 外侧 +D 方向 1 格 × 高 2 绝对禁放。楼梯/梯子起点落在禁放区会挡门。
        // 楼梯第 2、3 级正好落在门上半格和门楣位置——起点离门 1~2 格必堵。
        if (!doorReserved.isEmpty() && !circStarts.isEmpty()) {
            for (int[] door : doorReserved) {
                int dx = door[0], dy = door[1], dz = door[2];
                int fc = door[3];
                if (fc < 0) continue;
                int[] d = ShapeExpander.facingDelta(fc);
                // 内侧禁放区：门沿 -facing 方向 2 格，y=dy 和 dy+1
                // 外侧禁放区：门沿 +facing 方向 1 格，y=dy 和 dy+1
                for (int[] cs : circStarts) {
                    int cx = cs[0], cy = cs[1], cz = cs[2], ct = cs[3];
                    String ctype = ct == 1 ? "stairs" : (ct == 2 ? "ladder" : "spiral");
                    // 内侧 2 格：x=dx-d[0]*1..2, z=dz-d[1]*1..2, y=dy/dy+1
                    // 外侧 1 格：x=dx+d[0]*1, z=dz+d[1]*1, y=dy/dy+1
                    boolean inInner = false, inOuter = false;
                    for (int k = 1; k <= 2; k++) {
                        if (cx == dx - d[0] * k && cz == dz - d[1] * k
                                && (cy == dy || cy == dy + 1)) { inInner = true; break; }
                    }
                    if (!inInner && cx == dx + d[0] && cz == dz + d[1]
                            && (cy == dy || cy == dy + 1)) { inOuter = true; }
                    if (inInner || inOuter) {
                        stepErrors.add("[" + ctype + "] 起点 (" + cx + "," + cy + "," + cz
                                + ") 落在门 (" + dx + "," + dy + "," + dz + ") 的"
                                + (inInner ? "内侧" : "外侧") + "入口净空区，会挡门！"
                                + "楼梯/梯子起点距门至少 2 格，且上行方向不得朝门。");
                    }
                }
            }
        }
        if (!stepErrors.isEmpty()) {
            // 【第1批·增量】不再整份拒绝：通过步骤照常执行，失败步骤以 step_index+错误码
            // 注入 parseWarning（system 角色），模型只 patch 失败项，不再重发整份 16 步计划。
            // 跨 step 校验错误（spiral 洞口覆盖/门净空）没有具体 step_index，前置 "plan:"
            String errText = "【几何校验】以下步骤未执行，其余步骤照常执行。请用 build_plan 只重发这些失败步骤"
                    + "（patch_steps，step_index 按原数组位置）：\n  - " + String.join("\n  - ", stepErrors);
            if (steps.isEmpty()) {
                // 所有步骤都失败：没有可执行的，只能拒绝
                return error("build_plan 全部 " + stepErrors.size() + " 个步骤几何校验失败，无步骤可执行：\n  - "
                        + String.join("\n  - ", stepErrors));
            }
            stepWarnings.add(errText);
        }
        if (steps.isEmpty()) {
            return error("build_plan 的所有步骤都为空");
        }
        AgentAction action = new AgentAction(Type.BUILD_PLAN, null, 0, 0, 0, 0, null, null, steps, null, null, null);
        // 【P1-E】有警告（含增量校验的错误明细）但无致命错误：正常执行通过步骤，警告以 system 角色提示
        if (!stepWarnings.isEmpty()) {
            action = action.withWarning(String.join("\n", stepWarnings));
        }
        return action;
    }

    /**
     * 【V7-6】单个 build_plan step 的几何校验（供启动自检逐 step 复用）。
     * 通过返回 null，失败返回错误信息。
     * 只做 expandShape 内的几何校验（体积上限/单点豁免/spiral 尺寸/越界等），
     * 不做 E4 跨 step 交叉校验（那需要整份 plan 的上下文，只能在 parseBuildPlan 里做）。
     */
    public static String verifyStepGeometry(JsonObject stepObj) {
        return ShapeExpander.verifyStepGeometry(stepObj);
    }

    public static String dirOf(int dx, int dz) {
        return ShapeExpander.dirOf(dx, dz);
    }

    private static String str(JsonObject o, String k, String d) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : d;
    }

    private static int intOr(JsonObject o, String k, int d) {
        try { return o.has(k) ? o.get(k).getAsInt() : d; } catch (Exception e) { return d; }
    }
}
