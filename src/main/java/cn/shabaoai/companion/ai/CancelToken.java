/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.ai;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * 线程安全的物理取消令牌（用于立刻中断飞行中的 HTTP/SSE 流与多步 Agent 链路）。
 *
 * <p>相比仅在轮次之间轮询布尔值，CancelToken 允许注册底层 IO 钩子（例如关闭
 * {@code InputStream} / 取消 {@code CompletableFuture}），在玩家喊 {@code stop}
 * 或下线时物理终止网络流，杜绝僵尸请求继续烧 token 与残留动作落地。
 */
public final class CancelToken {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void cancel() {
        if (cancelled.compareAndSet(false, true)) {
            for (Runnable hook : listeners) {
                try {
                    hook.run();
                } catch (Exception ignored) {
                }
            }
            listeners.clear();
        }
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public boolean isValid() {
        return !cancelled.get();
    }

    public BooleanSupplier asValidSupplier() {
        return () -> !cancelled.get();
    }

    /**
     * 注册取消钩子；若注册时令牌已取消，立即同步触发该钩子。
     */
    public void onCancel(Runnable hook) {
        if (hook == null) return;
        if (cancelled.get()) {
            try {
                hook.run();
            } catch (Exception ignored) {
            }
            return;
        }
        listeners.add(hook);
        // 双检防竞态：add 过程中另一线程恰好调用了 cancel()
        if (cancelled.get() && listeners.remove(hook)) {
            try {
                hook.run();
            } catch (Exception ignored) {
            }
        }
    }
}
