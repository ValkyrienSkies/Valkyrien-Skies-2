package org.valkyrienskies.mod.forge.mixin.compat.codechicken;

import codechicken.lib.data.MCDataByteBuf;
import codechicken.lib.packet.ICustomPacketHandler.IClientPacketHandler;
import codechicken.lib.packet.PacketCustom;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.assembly.SeamlessChunksManager;

@Pseudo
@Mixin(targets = "codechicken.multipart.network.MultiPartCPH", remap = false)
public abstract class MixinMultiPartCPH {

    @Unique private static final int VS_TILE_DESCRIPTION = 1;
    @Unique private static final int VS_ADD_PART = 2;
    @Unique private static final int VS_REMOVE_PART = 3;
    @Unique private static final int VS_UPDATE_PART = 4;

    @Inject(method = "handlePacket", at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$queuePartUpdate(final PacketCustom packet, final Minecraft mc,
        final ClientPacketListener listener, final CallbackInfo ci) {
        final SeamlessChunksManager chunks = SeamlessChunksManager.get();
        if (chunks == null || mc.level == null || mc.getConnection() != listener) return;

        final ByteBuf buffer = packet.toPacketBuffer();
        final MCDataByteBuf header = new MCDataByteBuf(buffer.duplicate());
        final int type = packet.getType();
        switch (type) {
            case VS_TILE_DESCRIPTION -> {
                if (header.readVarInt() <= 0) return;
            }
            case VS_ADD_PART -> {}
            case VS_REMOVE_PART, VS_UPDATE_PART -> header.readByte();
            default -> {
                return;
            }
        }

        final BlockPos pos = header.readPos();
        if (chunks.queueBlockAction(pos, mc.level, () -> vs$copyPacket(type, buffer, mc, listener))) {
            ci.cancel();
        }
    }

    @Unique
    private Runnable vs$copyPacket(final int type, final ByteBuf buffer, final Minecraft mc,
        final ClientPacketListener listener) {
        final byte[] bytes = new byte[buffer.readableBytes() + 1];
        bytes[0] = (byte) type;
        buffer.getBytes(buffer.readerIndex(), bytes, 1, bytes.length - 1);
        return () -> {
            final ByteBuf copy = Unpooled.wrappedBuffer(bytes);
            try {
                ((IClientPacketHandler) this).handlePacket(new PacketCustom(copy), mc, listener);
            } finally {
                copy.release();
            }
        };
    }
}
