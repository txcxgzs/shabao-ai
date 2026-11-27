#!/usr/bin/env python3
"""
隔离沙盒自动启游戏抓 Bug 启动器（绝不修改 .minecraft 正式存档与 mods）。

用法：
  python tools/launch_autotest.py                 # 默认编译 remapJar 并用本地 Mock SSE 启动真游戏直进存档跑完退出
  python tools/launch_autotest.py --mode real     # 复用你 config/shabao-ai.json 里的真实 LLM 跑实机套件
  python tools/launch_autotest.py --skip-build    # 跳过 Gradle 打包，直接复用 build/libs 下最新 jar
  python tools/launch_autotest.py --keep-open     # 跑完不自动关游戏，留给你看现场建筑
"""

import argparse
import glob
import http.server
import json
import os
import platform
import shutil
import socketserver
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MC_ROOT = Path(os.environ.get("APPDATA", "")) / ".minecraft"
VERSION_NAME = "1.21.1-Fabric 0.19.3"
VERSION_DIR = MC_ROOT / "versions" / VERSION_NAME
SANDBOX = ROOT / "build" / "autotest_run"
INIT_SCRIPT = Path(
    r"C:\Users\Administrator\.gemini\antigravity\brain\dee81cd6-5dcc-4a76-abc7-7280076e1ab1\scratch\aliyun-repo-init.gradle"
)


def is_rule_allowed(rules):
    if not rules:
        return True
    allowed = False
    for r in rules:
        action = r.get("action") == "allow"
        if "features" in r:
            # 忽略 feature-gated 客户端参数规则
            continue
        os_rule = r.get("os")
        if os_rule:
            if os_rule.get("name") and os_rule["name"] != "windows":
                continue
            if os_rule.get("arch") and os_rule["arch"] == "x86":
                continue
        allowed = action
    return allowed


def maven_to_path(coord: str) -> Path:
    parts = coord.split(":")
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = f"-{parts[3]}" if len(parts) > 3 else ""
    return Path(*group.split(".")) / artifact / version / f"{artifact}-{version}{classifier}.jar"


def collect_classpath_and_natives(natives_dir: Path) -> list[str]:
    meta = json.loads((VERSION_DIR / f"{VERSION_NAME}.json").read_text(encoding="utf-8"))
    cp: list[str] = []
    seen: set[str] = set()
    libs_root = MC_ROOT / "libraries"
    natives_dir.mkdir(parents=True, exist_ok=True)

    for lib in meta.get("libraries", []):
        if not is_rule_allowed(lib.get("rules")):
            continue
        rel = None
        dl = lib.get("downloads", {})
        if "artifact" in dl and "path" in dl["artifact"]:
            rel = Path(dl["artifact"]["path"])
        elif "name" in lib:
            rel = maven_to_path(lib["name"])
        if rel is None:
            continue
        jar_path = libs_root / rel
        if not jar_path.is_file():
            continue

        name_lower = jar_path.name.lower()
        if "natives-windows" in name_lower:
            # 只解压 x64 原生库（跳过 -x86 和 -arm64）
            if "-x86" not in name_lower and "-arm64" not in name_lower:
                with zipfile.ZipFile(jar_path, "r") as zf:
                    for member in zf.namelist():
                        if member.lower().endswith(".dll"):
                            target = natives_dir / Path(member).name
                            if not target.exists():
                                target.write_bytes(zf.read(member))
            continue

        s = str(jar_path)
        if s not in seen:
            seen.add(s)
            cp.append(s)

    version_jar = VERSION_DIR / f"{VERSION_NAME}.jar"
    if not version_jar.is_file():
        raise FileNotFoundError(f"找不到版本 jar: {version_jar}")
    cp.append(str(version_jar))
    return cp


class MockStats:
    def __init__(self):
        self.lock = threading.Lock()
        self.requests = 0
        self.saw_steer = False
        self.sse_aborted = False
        self.mcp_called = False


def start_mock_mcp_server(stats: MockStats):
    class McpHandler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            pass

        def do_POST(self):
            length = int(self.headers.get("Content-Length", "0"))
            rpc = json.loads(self.rfile.read(length).decode("utf-8", errors="replace"))
            if "id" not in rpc:
                self.send_response(202)
                self.end_headers()
                return
            rid = rpc["id"]
            method = rpc.get("method", "")
            res = {}
            if method == "initialize":
                res = {"protocolVersion": "2025-11-25", "capabilities": {}}
            elif method == "tools/list":
                res = {"tools": [{
                    "name": "lookup_lore",
                    "description": "查询测试设定",
                    "inputSchema": {"type": "object", "properties": {"topic": {"type": "string"}}}
                }]}
            elif method == "tools/call":
                with stats.lock:
                    stats.mcp_called = True
                topic = rpc.get("params", {}).get("arguments", {}).get("topic", "未知")
                res = {"content": [{"type": "text", "text": f"沙包MCP知识库命中:{topic}"}]}
            body = json.dumps({"jsonrpc": "2.0", "id": rid, "result": res}, ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Mcp-Session-Id", "mock-mcp-1")
            self.end_headers()
            self.wfile.write(body)

    class ReusableMCP(socketserver.ThreadingMixIn, http.server.HTTPServer):
        daemon_threads = True

    srv = ReusableMCP(("127.0.0.1", 0), McpHandler)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, port


def start_mock_llm_server(stats: MockStats):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            pass

        def do_POST(self):
            if not self.path.endswith("/chat/completions"):
                self.send_error(404)
                return
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8", errors="replace")
            req = json.loads(raw)
            stream = bool(req.get("stream", False))
            msgs = req.get("messages", [])
            user_texts = [str(m.get("content", "")) for m in msgs if m.get("role") == "user"]
            # 只看真实对话部分（剥离瞬态 <runtime_state> 中的历史回忆），避免历史关键词与结尾瞬态 user 消息误导判断
            clean_users = [t.split("<runtime_state>")[0] for t in user_texts]
            last_user = next((t for t in reversed(clean_users) if t.strip()), "")
            combined_user = "\n".join(clean_users)
            last_real_user_idx = max(
                (i for i, m in enumerate(msgs)
                 if m.get("role") == "user" and str(m.get("content", "")).split("<runtime_state>")[0].strip()),
                default=-1,
            )
            has_tool_result_this_turn = any(m.get("role") == "tool" for m in msgs[last_real_user_idx + 1:])

            with stats.lock:
                stats.requests += 1
                if "[中途补充/纠偏]" in combined_user:
                    stats.saw_steer = True

            # Case A: 测试硬急停（大城堡 → 慢速流式拖 12 秒，验证 CancelToken 秒级物理断开）
            if "大城堡" in last_user:
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                self.end_headers()
                try:
                    for i in range(40):
                        chunk = {
                            "id": "chatcmpl-mock",
                            "object": "chat.completion.chunk",
                            "choices": [{"index": 0, "delta": {"content": f"第{i}字"}, "finish_reason": None}],
                        }
                        self.wfile.write(f"data: {json.dumps(chunk, ensure_ascii=False)}\n\n".encode("utf-8"))
                        self.wfile.flush()
                        time.sleep(0.25)
                except (BrokenPipeError, ConnectionResetError, OSError):
                    with stats.lock:
                        stats.sse_aborted = True
                return

            # Case B: 测试 STEER（首步先延迟 0.7s 再返回 scan，让中途插话切实撞进进行中的多步循环）
            if "小木棚" in combined_user:
                if not has_tool_result_this_turn and "[中途补充/纠偏]" not in combined_user:
                    time.sleep(0.7)
                    tool_calls = [{
                        "id": "call_mock_scan_1",
                        "type": "function",
                        "function": {"name": "scan", "arguments": json.dumps({"x": 0, "y": 0, "z": 0, "radius": 4})},
                    }]
                    self._reply(stream, "", tool_calls)
                else:
                    reply_text = "收到圆石补充，小棚调整好了。" if "[中途补充/纠偏]" in combined_user else "小棚查看完毕。"
                    tool_calls = [{
                        "id": "call_mock_finish_2",
                        "type": "function",
                        "function": {"name": "finish", "arguments": json.dumps({"reply": reply_text}, ensure_ascii=False)},
                    }]
                    self._reply(stream, "", tool_calls)
                return

            # Case C: 测 MCP 工具调用（检查 tools 里含 mcp_demo_lookup_lore 并触发一次真实调用）
            if "MCP工具" in last_user:
                if not has_tool_result_this_turn:
                    tool_names = [t.get("function", {}).get("name", "") for t in req.get("tools", [])]
                    if "mcp_demo_lookup_lore" in tool_names:
                        self._reply(stream, "", [{
                            "id": "call_mock_mcp_1",
                            "type": "function",
                            "function": {"name": "mcp_demo_lookup_lore", "arguments": json.dumps({"topic": "沙包设定"}, ensure_ascii=False)},
                        }])
                    else:
                        self._reply(stream, "", [{
                            "id": "call_mock_mcp_missing",
                            "type": "function",
                            "function": {"name": "finish", "arguments": json.dumps({"reply": "未发现MCP工具"}, ensure_ascii=False)},
                        }])
                else:
                    self._reply(stream, "", [{
                        "id": "call_mock_mcp_done",
                        "type": "function",
                        "function": {"name": "finish", "arguments": json.dumps({"reply": "已通过 MCP 工具检索沙包设定并完成调用！随时准备帮你建造或探路。"}, ensure_ascii=False)},
                    }], reasoning="已读取 mcp_demo_lookup_lore 返回的知识库摘要，整理后简洁答复主人。")
                return

            # Case D: 普通问答 / 重置后测试
            tool_calls = [{
                "id": "call_mock_finish_simple",
                "type": "function",
                "function": {"name": "finish", "arguments": json.dumps({"reply": "我在沙盒测试现场呢。"}, ensure_ascii=False)},
            }]
            self._reply(stream, "", tool_calls)

        def _reply(self, stream: bool, content: str, tool_calls: list, reasoning: str = ""):
            if not stream:
                msg_obj = {"role": "assistant", "content": content, "tool_calls": tool_calls}
                if reasoning:
                    msg_obj["reasoning_content"] = reasoning
                body = {
                    "id": "chatcmpl-mock",
                    "object": "chat.completion",
                    "choices": [{"index": 0, "message": msg_obj, "finish_reason": "tool_calls"}],
                    "usage": {"prompt_tokens": 350, "completion_tokens": 30, "total_tokens": 380},
                }
                raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
                return

            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.end_headers()
            if reasoning:
                chunk_r = {"id": "chatcmpl-mock", "object": "chat.completion.chunk",
                           "choices": [{"index": 0, "delta": {"reasoning_content": reasoning}, "finish_reason": None}]}
                self.wfile.write(f"data: {json.dumps(chunk_r, ensure_ascii=False)}\n\n".encode("utf-8"))
            tc_deltas = []
            for idx, tc in enumerate(tool_calls):
                tc_deltas.append({
                    "index": idx,
                    "id": tc["id"],
                    "type": "function",
                    "function": {"name": tc["function"]["name"], "arguments": tc["function"]["arguments"]},
                })
            chunk1 = {"id": "chatcmpl-mock", "object": "chat.completion.chunk",
                      "choices": [{"index": 0, "delta": {"tool_calls": tc_deltas}, "finish_reason": None}]}
            chunk2 = {"id": "chatcmpl-mock", "object": "chat.completion.chunk",
                      "choices": [{"index": 0, "delta": {}, "finish_reason": "tool_calls"}],
                      "usage": {"prompt_tokens": 350}}
            self.wfile.write(f"data: {json.dumps(chunk1, ensure_ascii=False)}\n\n".encode("utf-8"))
            self.wfile.write(f"data: {json.dumps(chunk2, ensure_ascii=False)}\n\n".encode("utf-8"))
            self.wfile.write(b"data: [DONE]\n\n")
            self.wfile.flush()

    class ReusableTCPServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
        daemon_threads = True

    srv = ReusableTCPServer(("127.0.0.1", 0), Handler)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    return srv, port


def find_built_mod_jar() -> Path:
    candidates = sorted(
        [p for p in (ROOT / "build" / "libs").glob("shabao-ai-companion-*.jar")
         if "-dev" not in p.name and "-sources" not in p.name and "-internal" not in p.name],
        key=lambda p: p.stat().st_mtime,
        reverse=True,
    )
    if not candidates:
        raise FileNotFoundError("未找到 build/libs/shabao-ai-companion-*.jar，请先编译 remapJar")
    return candidates[0]


def prepare_sandbox(mod_jar: Path, mode: str, mock_port: int | None, mcp_port: int | None):
    if SANDBOX.exists():
        # 保留 natives 避免重复解压，其余清空重拷保证干净可复现
        for sub in ["mods", "saves", "logs", "screenshots", "config", "shabao-ai-memory"]:
            p = SANDBOX / sub
            if p.exists():
                shutil.rmtree(p, ignore_errors=True)
    SANDBOX.mkdir(parents=True, exist_ok=True)

    # 1. Mods：复制原依赖，但只放刚编好的 shabao-ai jar
    mods_out = SANDBOX / "mods"
    mods_out.mkdir(parents=True, exist_ok=True)
    for jar in (VERSION_DIR / "mods").glob("*.jar"):
        if jar.name.lower().startswith("shabao-ai"):
            continue
        shutil.copy2(jar, mods_out / jar.name)
    shutil.copy2(mod_jar, mods_out / mod_jar.name)

    # 2. Config：拷贝原配置，mock 模式下覆写副本里的 baseUrl 指向本地假端点
    cfg_src = VERSION_DIR / "config"
    cfg_out = SANDBOX / "config"
    if cfg_src.exists():
        shutil.copytree(cfg_src, cfg_out, dirs_exist_ok=True)
    else:
        cfg_out.mkdir(parents=True, exist_ok=True)
    if mode == "mock" and mock_port is not None:
        cfg_file = cfg_out / "shabao-ai.json"
        cfg_data = json.loads(cfg_file.read_text(encoding="utf-8")) if cfg_file.exists() else {}
        llm = cfg_data.setdefault("llm", {})
        llm["baseUrl"] = f"http://127.0.0.1:{mock_port}/v1"
        llm["apiKey"] = "sk-autotest-mock"
        llm["model"] = "autotest-mock"
        cfg_data["streamOutput"] = True
        cfg_data["chatProgressInChatBox"] = False
        if mcp_port is not None:
            cfg_data["mcpServers"] = [{
                "name": "demo",
                "transport": "http",
                "command": "",
                "args": [],
                "url": f"http://127.0.0.1:{mcp_port}/mcp",
                "headers": {},
                "enabled": True,
            }]
        cfg_file.write_text(json.dumps(cfg_data, ensure_ascii=False, indent=2), encoding="utf-8")

    # 3. Save：完整复制测试存档副本，删除 session.lock
    save_name = "新的世界"
    save_src = VERSION_DIR / "saves" / save_name
    if not save_src.exists():
        saves_list = list((VERSION_DIR / "saves").iterdir())
        if not saves_list:
            raise FileNotFoundError(f"{VERSION_DIR / 'saves'} 下没有可用存档")
        save_src = saves_list[0]
        save_name = save_src.name
    save_out = SANDBOX / "saves" / save_name
    shutil.copytree(save_src, save_out, dirs_exist_ok=True)
    lock_file = save_out / "session.lock"
    if lock_file.exists():
        lock_file.unlink()

    # 4. options.txt：失焦不暂停 + 关教学弹窗
    opts_out = SANDBOX / "options.txt"
    src_opts = VERSION_DIR / "options.txt"
    opts_lines = src_opts.read_text(encoding="utf-8", errors="replace").splitlines() if src_opts.exists() else []
    kv = {}
    for line in opts_lines:
        if ":" in line:
            k, v = line.split(":", 1)
            kv[k] = v
    kv["pauseOnLostFocus"] = "false"
    kv["tutorialStep"] = "none"
    kv["onboardAccessibility"] = "false"
    kv["skipMultiplayerWarning"] = "true"
    opts_out.write_text("\n".join(f"{k}:{v}" for k, v in kv.items()) + "\n", encoding="utf-8")
    return save_name


def run_build():
    cmd = ["cmd", "/c", "gradlew.bat", "remapJar", "--no-daemon", "--console=plain"]
    if INIT_SCRIPT.is_file():
        cmd += ["-I", str(INIT_SCRIPT)]
    print("[autotest] 构建 remapJar ...")
    res = subprocess.run(cmd, cwd=str(ROOT))
    if res.returncode != 0:
        sys.exit(res.returncode)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["mock", "real"], default="mock")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--keep-open", action="store_true")
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()

    if not args.skip_build:
        run_build()

    mod_jar = find_built_mod_jar()
    print(f"[autotest] 使用构建包: {mod_jar.name}")

    mock_stats = MockStats()
    mock_srv = None
    mock_port = None
    mcp_srv = None
    mcp_port = None
    if args.mode == "mock":
        mock_srv, mock_port = start_mock_llm_server(mock_stats)
        mcp_srv, mcp_port = start_mock_mcp_server(mock_stats)
        print(f"[autotest] 本地 Mock SSE 启动于 http://127.0.0.1:{mock_port}/v1 | Mock MCP 于 http://127.0.0.1:{mcp_port}/mcp")

    natives_dir = SANDBOX / "natives"
    cp = collect_classpath_and_natives(natives_dir)
    save_name = prepare_sandbox(mod_jar, args.mode, mock_port, mcp_port)

    jvm_args = [
        "java",
        "-Xmx2G",
        "-XX:+IgnoreUnrecognizedVMOptions",
        "-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump",
        f"-Djava.library.path={natives_dir}",
        f"-Djna.tmpdir={natives_dir}",
        f"-Dorg.lwjgl.system.SharedLibraryExtractPath={natives_dir}",
        f"-Dio.netty.native.workdir={natives_dir}",
        "-Dminecraft.launcher.brand=shabao-autotest",
        "-Dminecraft.launcher.version=1.0",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        "-Dshabaoai.autotest=true",
        f"-Dshabaoai.autotest.exit={'false' if args.keep_open else 'true'}",
        "-cp", ";".join(cp),
        "net.fabricmc.loader.impl.launch.knot.KnotClient",
        "--username", "ShabaoTester",
        "--version", VERSION_NAME,
        "--gameDir", str(SANDBOX),
        "--assetsDir", str(MC_ROOT / "assets"),
        "--assetIndex", "17",
        "--uuid", "00000000000030010000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "1280",
        "--height", "720",
        "--quickPlaySingleplayer", save_name,
    ]

    print(f"[autotest] 拉起隔离 Minecraft 客户端 -> 存档 '{save_name}' (mode={args.mode})...")
    proc = subprocess.Popen(jvm_args, cwd=str(SANDBOX))
    try:
        rc = proc.wait(timeout=args.timeout)
        print(f"[autotest] 游戏进程退出，code={rc}")
    except subprocess.TimeoutExpired:
        print(f"[autotest] 警告：超时 {args.timeout}s，强制终止测试进程")
        proc.kill()
        rc = 124
    finally:
        if mock_srv:
            mock_srv.shutdown()
        if mcp_srv:
            mcp_srv.shutdown()

    report_path = SANDBOX / "logs" / "shabao-ai-autotest.json"
    shots = list((SANDBOX / "screenshots").glob("*.png")) if (SANDBOX / "screenshots").exists() else []
    print(f"[autotest] 截图数量: {len(shots)} {[p.name for p in shots]}")
    if args.mode == "mock":
        print(f"[autotest] Mock 观测: requests={mock_stats.requests}, saw_steer={mock_stats.saw_steer}, sse_aborted_by_stop={mock_stats.sse_aborted}, mcp_called={mock_stats.mcp_called}")

    if not report_path.is_file():
        print(f"[autotest] ERROR: 未找到报告 {report_path}，请检查 {SANDBOX / 'logs' / 'latest.log'}")
        sys.exit(1)

    report = json.loads(report_path.read_text(encoding="utf-8"))
    print(json.dumps(report, ensure_ascii=False, indent=2))
    if report.get("failed", 0) > 0:
        sys.exit(2)


if __name__ == "__main__":
    main()
