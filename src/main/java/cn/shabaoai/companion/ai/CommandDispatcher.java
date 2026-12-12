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

import cn.shabaoai.companion.entity.CompanionEntity;
import cn.shabaoai.companion.entity.CompanionManager;
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;
import net.minecraft.server.command.CommandOutput;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 受控 Minecraft 指令执行器：白名单过滤、execute 解包、kill 正向选择器及幂等护栏。
 */
final class CommandDispatcher {

    static final String SELF_COMPANION_TARGET = "__shabao_self__";
    private static final Pattern SELF_COMPANION_PATTERN = Pattern.compile(
            "__shabao_self__|@e\\s*\\[\\s*(?:type\\s*=\\s*shabao_ai:companion(?:\\s*,\\s*(?:limit\\s*=\\s*1|sort\\s*=\\s*nearest))*|limit\\s*=\\s*1\\s*,\\s*type\\s*=\\s*shabao_ai:companion)\\s*]");

    private CommandDispatcher() {}

    private static final String[] ALLOWED_COMMANDS = {
        "give ", "time ", "weather ", "tp ", "gamemode ", "effect ",
        "kill ", "clear ", "enchant ", "xp ",
        "list ", "locate "
    };
    private static final String ALLOWED_DISPLAY = "give/time/weather/tp/gamemode/effect/kill(须带正向type=)/clear/enchant/xp/list/locate(仅限 locate_structure 工具的枚举结构，见下)（放方块请用 place/build_plan，禁止 setblock/fill）";
    private static final String LOCATE_ALLOWED_REGEX =
            "^locate structure #?minecraft:(village|stronghold|monument|mansion|"
                    + "ancient_city|trial_chambers|mineshaft|ruined_portal)$";

    private static final Map<String, String[]> CMD_TODO_ALIASES = Map.ofEntries(
            Map.entry("kill",     new String[]{"清理", "清怪", "杀", "击杀", "消灭", "除怪", "怪物"}),
            Map.entry("give",     new String[]{"给", "发放", "物品", "装备"}),
            Map.entry("time",     new String[]{"时间", "白天", "黑夜", "设时间"}),
            Map.entry("weather",  new String[]{"天气", "晴", "雨", "雷"}),
            Map.entry("tp",       new String[]{"传送", "移动", "前往"}),
            Map.entry("effect",   new String[]{"效果", "buff", "药水"}),
            Map.entry("gamemode", new String[]{"模式", "创造", "生存"}),
            Map.entry("clear",    new String[]{"清空", "清物品"}),
            Map.entry("enchant",  new String[]{"附魔"}),
            Map.entry("xp",       new String[]{"经验", "升级"}),
            Map.entry("locate",   new String[]{"定位", "找到", "寻找", "村庄", "要塞", "坐标"})
    );

    static String[] todoAliasesForVerb(String verb) {
        return verb == null ? null : CMD_TODO_ALIASES.get(verb);
    }

    private static boolean isKillCommand(String cmdKey) {
        return cmdKey.startsWith("kill ");
    }

    private static boolean hasNearbyEntityOfType(ServerPlayerEntity player, String cmdKey) {
        Matcher m = Pattern.compile("type\\s*=\\s*([a-z_]+)").matcher(cmdKey);
        if (!m.find()) return false;
        String typeName = m.group(1);
        var world = player.getServerWorld();
        Box box = new Box(
                player.getX() - 64, player.getY() - 64, player.getZ() - 64,
                player.getX() + 64, player.getY() + 64, player.getZ() + 64);
        for (Entity e : world.getEntitiesByClass(Entity.class, box, Entity::isAlive)) {
            String id = Registries.ENTITY_TYPE.getId(e.getType()).getPath();
            if (id.equals(typeName)) return true;
        }
        return false;
    }

    static String execute(ServerPlayerEntity player, String cmd, Set<String> executedCmds) {
        if (cmd == null || cmd.isBlank()) return "指令为空";

        String cmdKey = cmd.toLowerCase().trim();
        if (executedCmds != null && executedCmds.contains(cmdKey)) {
            if (isKillCommand(cmdKey) && hasNearbyEntityOfType(player, cmdKey)) {
                AgentLogger.logInfo("AI 指令幂等放行（附近仍有该类实体，补刀合法）: " + cmd);
            } else {
                AgentLogger.logInfo("AI 指令幂等拦截（重复）: " + cmd);
                return "[E_IDEMPOTENT] 该指令已执行过：" + cmd;
            }
        }

        String lowerCmd = cmd.toLowerCase().trim();
        String effective = lowerCmd;
        int unwrapDepth = 0;
        while (effective.startsWith("execute ")) {
            if (++unwrapDepth > 3) {
                AgentLogger.logInfo("AI 指令被拦截（execute 嵌套过深）: " + cmd);
                return "指令被拦截（安全限制）：execute 嵌套超过 3 层，拒绝执行。";
            }
            int runIdx = effective.lastIndexOf(" run ");
            if (runIdx < 0) {
                AgentLogger.logInfo("AI 指令被拦截（execute 无 run 部分）: " + cmd);
                return "指令被拦截（安全限制）：" + cmd + "。execute 指令必须包含 'run <实际指令>'，"
                        + "否则无法判断实际指令，拒绝执行。";
            }
            String prefix = effective.substring(0, runIdx);
            if (Pattern.compile("\\b(summon|store)\\b").matcher(prefix).find()) {
                AgentLogger.logInfo("AI execute 危险修饰符被拦截: " + cmd);
                return "指令被拦截（安全限制）：execute 不允许使用 summon / store 修饰子命令"
                        + "（会生成实体 / 写 NBT 记分板）。";
            }
            effective = effective.substring(runIdx + 5).trim();
        }
        boolean allowed = false;
        for (String prefix : ALLOWED_COMMANDS) {
            if (effective.startsWith(prefix)) { allowed = true; break; }
        }
        if (!allowed) {
            AgentLogger.logInfo("AI 指令被白名单拦截: " + cmd);
            return "指令被拦截（安全限制）：" + cmd + "。AI 只能执行这些指令：" + ALLOWED_DISPLAY
                    + "。以前 setblock/fill 放方块能用是框架漏洞，现已修复，不要再试——放方块一律用 place / build_plan。";
        }
        if (effective.startsWith("locate ")) {
            if (!effective.matches(LOCATE_ALLOWED_REGEX)) {
                AgentLogger.logInfo("AI locate 指令非白名单结构被拦截: " + cmd);
                return "指令被拦截（安全限制）：locate 只能定位 village/stronghold/monument/mansion/"
                        + "ancient_city/trial_chambers/mineshaft/ruined_portal 这 8 种结构。"
                        + "请直接用 locate_structure 工具（structure 参数枚举），不要手写 locate 指令。";
            }
        }
        if (effective.startsWith("kill ")) {
            Matcher m = Pattern.compile("type\\s*=\\s*(?!!)([a-z_:]+)").matcher(effective);
            if (!m.find()) {
                AgentLogger.logInfo("AI kill 指令无正向 type= 被拦截: " + cmd);
                return "指令被拦截（安全限制）：kill 必须指定【正向】目标类型，如 kill @e[type=zombie,distance=..40]。"
                        + "type=! 排除写法会连船/矿车/掉落物/画/盔甲架/经验球一起清除，禁止使用。"
                        + "要清多种怪物请分多条 kill 执行。";
            }
        }
        if (effective.contains("&&") || effective.contains("||")
                || effective.contains(";") || effective.contains("\n") || effective.contains("\r")) {
            AgentLogger.logInfo("AI 命令连接符被拦截: " + cmd);
            return "指令被拦截（安全限制）：Minecraft 命令不支持 && / || / ; 连接多条命令。"
                    + "请一条一条发，每次 command 只执行一条指令。";
        }

        if (player.getServer() == null) return "服务器不可用";

        if (requiresSelfCompanionTarget(effective)) {
            CompanionEntity companion = CompanionManager.get(player.getUuid());
            if (companion == null || !companion.isAlive()) {
                AgentLogger.logInfo("AI 传送沙包失败（当前玩家无活跃沙包）: " + cmd);
                return "未能传送沙包：当前玩家没有活跃的沙包实体（若已收起，请先用 /ai call 召唤）。";
            }
            effective = bindSelfCompanionTarget(effective, companion.getUuidAsString());
        }

        StringBuilder feedback = new StringBuilder();
        var source = player.getCommandSource().withLevel(2).withOutput(new CommandOutput() {
            @Override
            public void sendMessage(Text message) {
                feedback.append(message.getString()).append("\n");
            }
            @Override
            public boolean shouldReceiveFeedback() { return true; }
            @Override
            public boolean shouldBroadcastConsoleToOps() { return false; }
            @Override
            public boolean shouldTrackOutput() { return true; }
            @Override
            public boolean cannotBeSilenced() { return false; }
        });
        var commandManager = player.getServer().getCommandManager();
        var dispatcher = commandManager.getDispatcher();
        try {
            var parseResults = dispatcher.parse(effective, source);
            if (!parseResults.getExceptions().isEmpty()) {
                StringBuilder errs = new StringBuilder();
                parseResults.getExceptions().forEach((node, ex) ->
                        errs.append(ex.getMessage()).append("; "));
                AgentLogger.logInfo("AI 指令语法错误: " + cmd + " -> " + errs);
                return "指令语法错误: " + cmd + " -> " + errs
                        + "。注意 1.13+ 已移除 r=/rm= 选择器参数，半径请用 distance=..N（如 distance=..40）。"
                        + "type 用英文 ID（如 zombie、skeleton、creeper），不能用中文。";
            }
            commandManager.execute(parseResults, effective);
            AgentLogger.logInfo("AI 执行指令: " + effective);
            if (executedCmds != null) executedCmds.add(cmdKey);
            String fb = feedback.toString().trim();
            if (!fb.isEmpty()) {
                return "指令已执行: " + cmd + "\n指令反馈:\n" + fb;
            }
            return "指令已执行: " + cmd + "（无反馈输出）";
        } catch (Exception e) {
            String errMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            AgentLogger.logInfo("AI 指令执行失败: " + cmd + " 错误: " + errMsg);
            return "指令执行失败: " + cmd + " 错误: " + errMsg
                    + "。注意 1.13+ 已移除 r=/rm=，半径用 distance=..N。type 用英文 ID。";
        }
    }

    static boolean requiresSelfCompanionTarget(String effectiveCmd) {
        if (effectiveCmd == null) return false;
        String lower = effectiveCmd.toLowerCase(Locale.ROOT).trim();
        return lower.startsWith("tp ") && SELF_COMPANION_PATTERN.matcher(lower).find();
    }

    static String bindSelfCompanionTarget(String cmd, String companionUuid) {
        if (cmd == null || companionUuid == null || companionUuid.isBlank()) return cmd;
        return SELF_COMPANION_PATTERN.matcher(cmd).replaceAll(Matcher.quoteReplacement(companionUuid));
    }
}
