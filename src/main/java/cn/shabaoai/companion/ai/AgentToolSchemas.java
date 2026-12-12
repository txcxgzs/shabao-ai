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

import cn.shabaoai.companion.ai.mcp.McpClientManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Set;

/**
 * 构建供 OpenAI function calling 使用的工具 schema 定义与动态 MCP 工具合并。
 */
final class AgentToolSchemas {

    private static final Set<String> BACKGROUND_ALLOWED_TOOLS = Set.of(
            "scan", "query", "recall", "locate_structure",
            "set_goal", "cancel_goal", "complete_goal", "pause_goal", "resume_wait",
            "start_skill", "stop_skill", "wait", "wait_until", "speak",
            "set_cognition", "schedule_think", "finish"
    );

    private AgentToolSchemas() {}

    /** 后台大脑（thinkOnce）精简工具集：只保留后台合法的观察、运行时控制与 MCP 工具，过滤全部写世界工具。 */
    static JsonArray buildBackgroundToolDefinitions() {
        JsonArray all = buildToolDefinitions();
        JsonArray out = new JsonArray();
        for (int i = 0; i < all.size(); i++) {
            JsonObject toolObj = all.get(i).getAsJsonObject();
            String name = toolName(toolObj);
            if (BACKGROUND_ALLOWED_TOOLS.contains(name) || McpClientManager.get().hasTool(name)) {
                out.add(toolObj);
            }
        }
        return out;
    }

    private static String toolName(JsonObject toolObj) {
        if (toolObj == null || !toolObj.has("function")) return "";
        JsonObject fn = toolObj.getAsJsonObject("function");
        return fn != null && fn.has("name") ? fn.get("name").getAsString() : "";
    }

    static JsonArray buildToolDefinitions() {
        JsonArray tools = new JsonArray();
        // scan
        tools.add(tool("scan", "扫描周围环境（方块分布、生物、危险源）", obj(
                "type", "object",
                "properties", obj(
                        "x", num("世界坐标 X"), "y", num("世界坐标 Y"), "z", num("世界坐标 Z"),
                        "radius", num("扫描半径（最大32）")
                ),
                "required", arr("x", "y", "z")
        )));
        // query
        tools.add(tool("query", "查询环境快照（你的位置、地面基准、附近建筑）", obj("type", "object", "properties", new JsonObject())));
        // query_block
        tools.add(tool("query_block", "查询方块百科（用途、属性、放置规则）", obj(
                "type", "object",
                "properties", obj("block_id", str("方块ID如 oak_door")),
                "required", arr("block_id")
        )));
        // query_building
        tools.add(tool("query_building", "查询建筑教程。有效ID：stairwell、spiral_mining、branch_mining、cozy_house；"
                + "楼梯模板ID：stairwell_3x3_switchback、stairwell_2x2_spiral、stairs_straight_wall、ladder_shaft_1x1", obj(
                "type", "object",
                "properties", obj("building_id", str("建筑ID如 stairwell")),
                "required", arr("building_id")
        )));
        // recall
        tools.add(tool("recall", "检索跨会话情景记忆。支持自然语言、时间范围、事件类型；先粗查再用 memory_ids 下钻。", obj(
                "type", "object",
                "properties", obj(
                        "query", str("要回忆的情景，如 上次在矿洞里为什么停下来"),
                        "time", obj("type", "object", "description",
                                "时间过滤：last(如30m/2h/3d)、around、window、from、to，可组合"),
                        "types", obj("type", "array", "items", obj("type", "string", "enum", arr(
                                "USER_MESSAGE", "AI_REPLY", "GOAL_SET", "GOAL_CHANGED", "GOAL_CANCELLED",
                                "GOAL_COMPLETED", "GOAL_FAILED",
                                "SKILL_STARTED", "SKILL_STOPPED", "ACTION", "ACTION_FAILED", "WORLD_EVENT",
                                "DANGER", "PLAYER_HURT", "OBSERVATION", "WAIT_STARTED", "WAIT_ENDED",
                                "DIMENSION_CHANGED", "COGNITION_DECISION", "COURTSHIP_PROGRESS",
                                "RELATIONSHIP_CHANGED", "INTERACTION_STARTED", "INTERACTION_COMPLETED",
                                "INTERACTION_CANCELLED", "INTERACTION_FAILED"))),
                        "detail", obj("type", "string", "enum", arr("summary", "normal", "full")),
                        "limit", num("最多返回条数，1~100"),
                        "memory_ids", obj("type", "array", "items", str("上一轮返回的 episode_id"))
                )
        )));
        // place
        tools.add(tool("place", "放置一批方块（精细部件用）", obj(
                "type", "object",
                "properties", obj("blocks", obj("type", "array", "description",
                        "[[x,y,z,\"id\"],...]。床只写一个坐标（床尾）如 \"red_bed[facing=south]\"，床头自动朝 facing 方向延伸 1 格", "items", new JsonObject())),
                "required", arr("blocks")
        )));
        // build_plan
        tools.add(tool("build_plan", "批量建造（推荐）。steps数组每项可用shape指令或blocks数组", obj(
                "type", "object",
                "properties", obj("steps", obj("type", "array", "description", "建造步骤数组", "items", obj(
                        "type", "object",
                        "properties", obj(
                                "name", obj("type", "string", "description", "步骤名（如 砌外墙）"),
                                "shape", obj("type", "string", "description",
                                        "fill=实心填充(地基/楼板/屋顶) / wall=空心墙(砌墙用它) / "
                                        + "box=6面外壳(含底面+顶面，仅密封箱体用) / floor=楼板留洞(必须显式传hx1/hz1/hx2/hz2洞口) / "
                                        + "clear=削高+填平低洼(x1,z1,x2,z2矩形，y可选=目标高度，缺省自动取地表中位数；高于的削掉、低于的填土到同一水平) / "
                                        + "door=门(facing和block必填，门前1格自动清障) / stairs=直线楼梯(facing必填) / "
                                        + "spiral=2×2紧凑螺旋楼梯(x,y,z,height，等价 stairwell style=spiral) / "
                                        + "stairwell=语义楼梯(from_y/to_y/style，必须传x1/z1=楼梯井角) / ladder=梯子(facing=墙反方向)"),
                                "x1", num("世界坐标X起点"), "y1", num("世界坐标Y起点"), "z1", num("世界坐标Z起点"),
                                "x2", num("世界坐标X终点"), "y2", num("世界坐标Y终点"), "z2", num("世界坐标Z终点"),
                                "x", num("spiral 世界坐标X"), "y", num("spiral/clear 世界坐标Y"), "z", num("spiral 世界坐标Z"),
                                "height", num("spiral/ladder/stairs 高度或级数"), "count", num("stairs 直线段级数"),
                                "hx1", num("floor 洞口X起点"), "hz1", num("floor 洞口Z起点"),
                                "hx2", num("floor 洞口X终点"), "hz2", num("floor 洞口Z终点"),
                                "block", obj("type", "string", "description",
                                        "shape 步骤的材质 ID（唯一权威键，如 oak_planks / oak_log / glass）"),
                                "blocks", obj("type", "array", "description",
                                        "精细放置 [[x,y,z,\"id\"],...]（门窗/楼梯/装饰用；shape 步骤不要用此键）。"
                                        + "床只写一个坐标（床尾）+ 朝向如 \"red_bed[facing=south]\"，床头自动朝 facing 方向延伸 1 格",
                                        "items", new JsonObject()),
                                "facing", obj("type", "string", "description", "朝向：north/east/south/west"),
                                "hinge", obj("type", "string", "enum", arr("left", "right"), "description", "door 门轴侧"),
                                "style", obj("type", "string", "description", "stairwell 风格：spiral/switchback/straight（straight 需 facing 指定上行方向）"),
                                "inner", num("stairwell 内空尺寸，只能2或3"),
                                "from_y", num("楼梯起始楼板Y"), "to_y", num("楼梯到达楼板Y"),
                                "target_y", num("ladder 目标楼板Y"),
                                "path", obj("type", "array", "description", "stairs 多段路径；首段含x/y/z/facing/count，后续段含facing/count", "items", obj("type", "object"))
                        )
                ))),
                "required", arr("steps")
        )));
        // walk
        tools.add(tool("walk", "走向某处（同步等待到达/卡住/超时）", obj(
                "type", "object",
                "properties", obj(
                        "x", num("世界坐标X（坐标模式）"), "y", num("世界坐标Y"), "z", num("世界坐标Z"),
                        "floor", num("楼层号（楼层模式，如2=前往2楼）")
                )
        )));
        // plan
        tools.add(tool("plan", "任务规划（生成todo列表给玩家看）", obj(
                "type", "object",
                "properties", obj("todos", obj("type", "array", "items", str("步骤描述"))),
                "required", arr("todos")
        )));
        // command
        tools.add(tool("command", "执行MC指令（旧版自由指令，安全白名单限制）", obj(
                "type", "object",
                "properties", obj("cmd", str("指令内容（不带/）")),
                "required", arr("cmd")
        )));
        tools.add(tool("give", "给玩家物品", obj(
                "type", "object",
                "properties", obj("item", str("物品ID如 diamond"), "count", num("数量 1~64")),
                "required", arr("item")
        )));
        tools.add(tool("set_time", "设置时间", obj(
                "type", "object",
                "properties", obj("time", obj("type", "string", "enum", arr("day", "night"))),
                "required", arr("time")
        )));
        tools.add(tool("set_weather", "设置天气", obj(
                "type", "object",
                "properties", obj("weather", obj("type", "string", "enum", arr("clear", "rain", "thunder"))),
                "required", arr("weather")
        )));
        tools.add(tool("effect", "给玩家药水效果", obj(
                "type", "object",
                "properties", obj("effect", str("效果ID如 speed"), "seconds", num("时长秒"), "amplifier", num("等级")),
                "required", arr("effect")
        )));
        tools.add(tool("kill_type", "清除指定类型怪物", obj(
                "type", "object",
                "properties", obj("type", str("怪物英文ID如 zombie"), "distance", num("半径 1~64")),
                "required", arr("type")
        )));
        tools.add(tool("tp_self", "传送自己到坐标（不打断玩家）", obj(
                "type", "object",
                "properties", obj("x", num("X"), "y", num("Y"), "z", num("Z")),
                "required", arr("x", "y", "z")
        )));
        tools.add(tool("tp_player", "传送玩家到坐标（打断玩家操作，需玩家确认）", obj(
                "type", "object",
                "properties", obj("x", num("X"), "y", num("Y"), "z", num("Z")),
                "required", arr("x", "y", "z")
        )));
        tools.add(tool("locate_structure", "定位最近的结构（村庄/要塞/海底神殿/林地府邸/远古城市/试炼密室/废弃矿井/废弃传送门），返回坐标与距离", obj(
                "type", "object",
                "properties", obj("structure", obj("type", "string", "enum",
                        arr("village", "stronghold", "monument", "mansion", "ancient_city",
                                "trial_chambers", "mineshaft", "ruined_portal"),
                        "description", "结构类型")),
                "required", arr("structure")
        )));
        tools.add(tool("verify_path", "检查两层楼板间的3D可达性", obj(
                "type", "object",
                "properties", obj(
                        "from_floor", num("起点楼层"), "to_floor", num("终点楼层"),
                        "from_x", num("起点X"), "from_y", num("起点Y"), "from_z", num("起点Z"),
                        "to_x", num("终点X"), "to_y", num("终点Y"), "to_z", num("终点Z")
                )
        )));
        tools.add(tool("open_door", "打开指定坐标的门（切换门方块 open=true，上下两格同步）", obj(
                "type", "object",
                "properties", obj("x", num("门的方块坐标X"), "y", num("门下半格Y"), "z", num("门的方块坐标Z")),
                "required", arr("x", "y", "z")
        )));
        tools.add(tool("close_door", "关闭指定坐标的门（切换门方块 open=false，上下两格同步）", obj(
                "type", "object",
                "properties", obj("x", num("门的方块坐标X"), "y", num("门下半格Y"), "z", num("门的方块坐标Z")),
                "required", arr("x", "y", "z")
        )));
        tools.add(tool("interact", "与方块交互（自动按类型处理）：箱子/桶/熔炉等容器=读取内容；门/活板门/栅栏门=切换开合；拉杆=切换；按钮=按下触发红石", obj(
                "type", "object",
                "properties", obj("x", num("目标方块X"), "y", num("目标方块Y"), "z", num("目标方块Z")),
                "required", arr("x", "y", "z")
        )));
        tools.add(tool("set_goal", "设定常驻目标（follow=跟随玩家 / build=建造 / mine_assist=挖矿协助 / companion=自由陪伴 / explore=探索），设定后本地技能自动执行，不再一步步调你", obj(
                "type", "object",
                "properties", obj(
                        "type", obj("type", "string", "enum",
                                arr("follow", "build", "mine_assist", "companion", "explore"),
                                "description", "目标类型"),
                        "params", obj("type", "object", "description", "可选目标参数（按目标类型附加）")
                ),
                "required", arr("type")
        )));
        tools.add(tool("cancel_goal", "彻底取消当前目标，立即停止目标关联跟随并释放目标技能；不会自动恢复默认跟随", obj(
                "type", "object",
                "properties", new JsonObject()
        )));
        tools.add(tool("start_skill", "启动技能（如 torch_place 自动插火把）", obj(
                "type", "object",
                "properties", obj("skill", str("技能ID，如 torch_place")),
                "required", arr("skill")
        )));
        tools.add(tool("stop_skill", "停止正在运行的技能", obj(
                "type", "object",
                "properties", obj("skill", str("技能ID，如 torch_place")),
                "required", arr("skill")
        )));
        tools.add(tool("wait", "进入等待状态，指定秒数后唤醒；不阻塞服务器线程", obj(
                "type", "object",
                "properties", obj(
                        "seconds", num("等待秒数（必须>0）"),
                        "reason", str("等待原因（可选）")
                ),
                "required", arr("seconds")
        )));
        tools.add(tool("wait_until", "等待某个条件满足或超时（如 player_distance>5）", obj(
                "type", "object",
                "properties", obj(
                        "condition", str("条件表达式，如 player_distance>5"),
                        "timeout", num("超时秒数（缺省30）")
                ),
                "required", arr("condition")
        )));
        tools.add(tool("speak", "直接对玩家说话（不结束任务）。想对玩家说话时优先用 speak 或 finish.reply", obj(
                "type", "object",
                "properties", obj("text", str("要说的话")),
                "required", arr("text")
        )));
        tools.add(tool("set_cognition", "设置当前目标的认知策略（决定你隔多久重新观察/思考一次）。"
                + "local=基本不主动思考（纯跟随/自动火把）；event=只有事件才思考（建筑执行/等待）；"
                + "adaptive=事件+约8~30秒自检（陪挖矿/探索）；active=约4~15秒持续认知（自由陪伴/一起冒险）。"
                + "开放式目标（自由探索/陪伴）框架会强制至少 adaptive，防止你偷懒成纯跟随；"
                + "具体间隔由框架硬性限制，你只需选模式，不要试图指定频率", obj(
                "type", "object",
                "properties", obj(
                        "mode", obj("type", "string", "enum", arr("local", "event", "adaptive", "active"), "description", "认知模式")
                ),
                "required", arr("mode")
        )));
        tools.add(tool("schedule_think", "预约下次主动思考的时间（不改变策略本身）。"
                + "比如'我过 12 秒再看看这个洞穴'", obj(
                "type", "object",
                "properties", obj("after", num("多少秒后再次思考（>0）")),
                "required", arr("after")
        )));
        tools.add(tool("complete_goal", "结束当前长期目标（不再常驻）。"
                + "与 finish 的区别：finish 只结束本轮思考、目标保持运行；"
                + "只有目标确实完成（如建筑完工、陪伴自然结束）时用 complete_goal；玩家取消任务时用 cancel_goal。"
                + "结束语无需传：GOAL_DONE 会自动唤醒你总结收尾", obj(
                "type", "object",
                "properties", obj()
        )));
        tools.add(tool("pause_goal", "暂停当前目标，进入等待玩家状态（停止跟随与动作）。"
                + "当玩家表达'先别/等一下/在这等我'等【暂时中断、之后还可能继续】的意思时调用；"
                + "与 cancel_goal 的区别：pause 保留目标，之后可用 resume_wait 或新指令恢复；"
                + "与 wait 的区别：wait 是定时等待（到点自动恢复），pause 是无限期等待玩家发话", obj(
                "type", "object",
                "properties", obj()
        )));
        tools.add(tool("resume_wait", "恢复等待中的目标（玩家说'行了/继续吧/我回来了/不用等了'等【恢复指令】时调用）。"
                + "会恢复跟随、恢复认知循环。没有等待中的目标时无副作用", obj(
                "type", "object",
                "properties", obj()
        )));
        tools.add(tool("relationship", "管理长期关系状态（与当前Goal正交）。"
                + "玩家本轮明确表达想发展伴侣关系时先调用 pursue_partner；每个独立玩家回合最多累计一次，"
                + "至少多次相处和表达达到框架门槛后才可调用 accept_partner。"
                + "绝不能在同一轮重复调用刷次数，也不能因一次表白直接接受。"
                + "end_partner/update_names/update_interaction_settings 也只响应玩家当前消息，后台思考不能擅自改变关系或权限", obj(
                "type", "object",
                "properties", obj(
                        "action", obj("type", "string", "enum", arr(
                                "pursue_partner", "accept_partner", "end_partner", "update_names",
                                "update_interaction_settings")),
                        "player_nickname", str("可选：AI以后对玩家使用的称呼，只有update_names读取"),
                        "companion_nickname", str("可选：玩家对AI使用的称呼，只有update_names读取"),
                        "interaction_policy", obj("type", "string", "enum", arr(
                                "OFF", "PLAYER_ONLY", "ASK_FIRST", "AUTONOMOUS"),
                                "description", "只有update_interaction_settings读取"),
                        "initiative", obj("type", "string", "enum", arr("LOW", "NORMAL", "HIGH"),
                                "description", "只有update_interaction_settings读取")
                ),
                "required", arr("action")
        )));
        tools.add(tool("social_interaction", "与所属玩家进行真实的身体互动。"
                + "hold_hand 会并排同向牵手约5秒后自然松开，release_hand 可提前松手；hug/kiss 会自动靠近、对齐、完成并恢复。"
                + "玩家要求停止当前任意互动时使用 cancel_interaction，不需要先判断当前互动类型。"
                + "只在 PARTNER 关系中使用；Runtime 会强制执行玩家的 OFF/PLAYER_ONLY/ASK_FIRST/AUTONOMOUS 权限。"
                + "动作可以静默完成，不要每次配固定台词，也不要强制玩家镜头或移动", obj(
                "type", "object",
                "properties", obj(
                        "action", obj("type", "string", "enum", arr(
                                "hold_hand", "release_hand", "hug", "kiss", "cancel_interaction"))
                ),
                "required", arr("action")
        )));
        JsonArray mcpTools = McpClientManager.get().buildOpenAiToolDefinitions();
        for (int i = 0; i < mcpTools.size(); i++) {
            tools.add(mcpTools.get(i));
        }
        tools.add(tool("finish", "结束本轮思考并可回复玩家；不会结束长期目标", obj(
                "type", "object",
                "properties", obj("reply", str("对玩家说的话"))
        )));
        return tools;
    }

    private static JsonObject tool(String name, String desc, JsonObject params) {
        JsonObject t = new JsonObject();
        t.addProperty("type", "function");
        JsonObject fn = new JsonObject();
        fn.addProperty("name", name);
        fn.addProperty("description", desc);
        fn.add("parameters", params);
        t.add("function", fn);
        return t;
    }

    private static JsonObject obj(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            String k = (String) kv[i];
            Object v = kv[i + 1];
            if (v instanceof String s) o.addProperty(k, s);
            else if (v instanceof Number n) o.addProperty(k, n);
            else if (v instanceof Boolean b) o.addProperty(k, b);
            else if (v instanceof JsonObject jo) o.add(k, jo);
            else if (v instanceof JsonArray ja) o.add(k, ja);
        }
        return o;
    }

    private static JsonObject str(String desc) {
        return obj("type", "string", "description", desc);
    }

    private static JsonObject num(String desc) {
        return obj("type", "integer", "description", desc);
    }

    private static JsonArray arr(Object... items) {
        JsonArray a = new JsonArray();
        for (Object item : items) {
            if (item instanceof String s) a.add(s);
            else if (item instanceof JsonObject jo) a.add(jo);
        }
        return a;
    }
}
