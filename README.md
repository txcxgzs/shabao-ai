# 沙包 AI (Shabao AI Companion)

面向 Minecraft 1.21.1（Fabric）的 AI 队友模组。游戏内生成一个可见、可寻路、能对话和建造的 AI 伙伴实体，可接入任意 OpenAI 兼容大模型（DeepSeek、豆包、GLM、Qwen、本地模型等）与语音服务。

- 下载发布版：[GitHub Releases](https://github.com/txcxgzs/shabao-ai/releases)
- 问题反馈：[GitHub Issues](https://github.com/txcxgzs/shabao-ai/issues)
- 讨论 QQ 群：`1107946207`

## 功能说明

- **对话与界面**：提供独立对话窗口（`G`）、快捷输入条（`H`）、实体右键直连对话与轻量 HUD 状态显示；支持纯文本及思考/工具执行过程折叠展示，也可开启普通聊天直接转发（`directChatMode`）。
- **语音交互**：按住 `V` 录音识别（ASR），支持 AI 回复语音播报（TTS）。
- **建造与地形**：支持自然语言下达建造与清平任务，开工前显示方块预览；自动校验门窗、楼梯朝向、附着物支撑与 3D 路径可达性，执行中可随时插话改向或 `/ai stop` 中断。
- **寻路与探索**：基于 3D 体素 A* 寻路，支持推门、梯子上下攀爬、跨沟临时搭桥以及常见原版结构定位。
- **常驻技能与记忆**：跟随、插火把、安全警戒等常规动作本地执行，不额外消耗模型调用；建筑坐标、情景事件线与对话历史随存档/配置落盘保存。
- **MCP 扩展工具**：内置轻量 `http` / `stdio` MCP 客户端，可在配置页直接添加外部工具与自定义请求头，单人世界保存即重载生效。
- **外观与互动**：内置 4 套皮肤并支持加载本地 PNG 自定义皮肤，支持自定义名称与好感互动设置。
- **权限限制**：命令执行通过参数化工具与白名单过滤（拦截 `op`/`stop`/`ban` 等管理指令）；默认禁用生存模式自动建造，覆盖已有方块前需玩家确认。

## 安装与依赖

前往 [Releases](https://github.com/txcxgzs/shabao-ai/releases) 下载 `shabao-ai-companion-<版本>.jar` 放入 `.minecraft/mods/` 目录即可。

| 依赖 | 版本要求 | 说明 |
|---|---|---|
| Minecraft | 1.21.1 | 游戏本体 |
| Java | >= 21 | 运行环境 |
| Fabric Loader | >= 0.16.0 | 加载器（推荐 0.19.3+） |
| Fabric API | 0.116.x | 必需依赖 |
| Cloth Config | >= 15.0.0 | 必需依赖（配置界面） |
| ModMenu | >= 11.0.0 | 推荐安装（提供模组配置入口） |

## 使用方法

### 快捷键

| 按键 | 功能 |
|---|---|
| `G` | 打开 / 关闭独立对话窗口 |
| `H` | 打开快捷输入条 |
| `V` | 按住录音进行语音输入（最长 30 秒，松开自动发送） |
| 右键点击沙包 | 直接打开与队友的对话窗口 |

### 游戏内配置

安装 ModMenu 后，在「模组 → 沙包 AI → 配置」中调整设置（写入 `config/shabao-ai.json` 并即时生效），分为 5 页：

1. **AI 角色**：名称、内置皮肤 / 本地自定义皮肤。
2. **通用 LLM**：`baseUrl`、`apiKey`、`model`、思考强度（`reasoningEffort`）、流式输出与 `useToolCalling` 开关。
3. **语音 (ASR/TTS)**：默认指向 MiMo（`https://api.xiaomimimo.com/v1`，模型 `mimo-v2.5-asr` / `mimo-v2.5-tts`），可替换为任意返回兼容格式（ASR `choices[0].message.content` / TTS base64 WAV `choices[0].message.audio.data`）的端点。
4. **游戏行为**：直接聊天转发、建造上限、生存模式建造许可、确认策略、互动粒子等。
5. **MCP 扩展工具**：增删改 `http` / `stdio` 外部工具服务与请求头。

> LLM 端点只需兼容标准 `POST {baseUrl}/chat/completions` 即可；不支持原生 `tool calling` 的模型会自动降级到结构化文本解析。

### 常用命令

| 命令 | 权限 | 说明 |
|---|---|---|
| `/ai call` | 所有玩家 | 召唤或重新拉回 AI 队友 |
| `/ai dismiss` | 所有玩家 | 让队友暂离 |
| `/ai stop` | 所有玩家 | 立即中断当前对话请求与建造任务 |
| `/ai reload` | 管理员 | 重载配置文件与 MCP 服务连接 |
| `/ai debug log [clear]` | 管理员 | 查看或清空最近运行日志（完整日志位于 `logs/shabao-ai-agent.log`） |
| `/ai debug memory [clear]` | 管理员 | 查看或清空当前玩家建筑记忆（位于 `shabao-ai-memory/`） |
| `/ai debug undo` | 管理员 | 撤回最近一次建造 |
| `/ai autotest` | 管理员 | 运行内置游戏内集成测试 |

## 源码构建

需要 JDK 21：

```bash
./gradlew unitTest
./gradlew remapJar
```

构建产物输出在 `build/libs/shabao-ai-companion-<版本>.jar`。

## 交流与反馈

- 讨论 QQ 群：**1107946207**
- Bug 反馈与建议：[GitHub Issues](https://github.com/txcxgzs/shabao-ai/issues)

## 鸣谢

- 感谢 **Verity 模组** 与 B 站 up 主 [点燃篝火的 Anrry](https://space.bilibili.com/522322575/) 在玩法创意与演示上的启发。
- 本项目代码均为独立原创编写，未复制或抄袭任何其他模组源码。

## 开源协议

[GNU AGPL-3.0](LICENSE) — Copyright (C) 2026 txcxgzs（沙包 AI / Shabao AI Companion）。

基于 AGPL-3.0 协议，任何分发修改版本或将其用于对外提供网络服务的行为，均需以相同协议公开对应源码并保留原始版权声明。
