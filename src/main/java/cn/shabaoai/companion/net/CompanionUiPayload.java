/*
 * Copyright (C) 2026 txcxgzs
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package cn.shabaoai.companion.net;

import cn.shabaoai.companion.ShabaoAiMod;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * 服务端 -> 客户端统一 UI 状态事件包（思考/流式预览、气泡对话消息、确认卡片、清空通知）。
 */
public record CompanionUiPayload(String kind, String title, String text, int durationMs) implements CustomPayload {
    public static final Id<CompanionUiPayload> ID =
            new Id<>(Identifier.of(ShabaoAiMod.MOD_ID, "ui_event"));

    public static final PacketCodec<RegistryByteBuf, CompanionUiPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.STRING, CompanionUiPayload::kind,
            PacketCodecs.STRING, CompanionUiPayload::title,
            PacketCodecs.STRING, CompanionUiPayload::text,
            PacketCodecs.VAR_INT, CompanionUiPayload::durationMs,
            CompanionUiPayload::new
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }

    public static CompanionUiPayload safe(String kind, String title, String text, int durationMs) {
        return new CompanionUiPayload(
                clamp(kind, 32),
                clamp(title, 128),
                clamp(text, 8000),
                durationMs);
    }

    private static String clamp(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
