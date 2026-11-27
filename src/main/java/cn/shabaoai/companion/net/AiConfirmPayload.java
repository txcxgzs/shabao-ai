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
 * 客户端 -> 服务端确认结果包（玩家在 HUD/对话面板点击或按 [Y/N] 快捷键响应）。
 */
public record AiConfirmPayload(boolean approved) implements CustomPayload {
    public static final Id<AiConfirmPayload> ID =
            new Id<>(Identifier.of(ShabaoAiMod.MOD_ID, "confirm_reply"));

    public static final PacketCodec<RegistryByteBuf, AiConfirmPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.BOOL, AiConfirmPayload::approved,
            AiConfirmPayload::new
    );

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
