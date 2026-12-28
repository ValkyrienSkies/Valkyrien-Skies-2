package org.valkyrienskies.mod.mixin.feature.explosions;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientboundExplodePacket.class)
public abstract class MixinClientboundExplodePacket {
    @ModifyExpressionValue(method = "write", at = @At(value = "FIELD",
        target = "Lnet/minecraft/network/protocol/game/ClientboundExplodePacket;toBlow:Ljava/util/List;"))
    private List<BlockPos> vs$encodableBlocks(final List<BlockPos> blocks) {
        final ClientboundExplodePacket packet = (ClientboundExplodePacket) (Object) this;
        final BlockPos origin = BlockPos.containing(packet.getX(), packet.getY(), packet.getZ());
        List<BlockPos> filtered = null;
        for (int i = 0; i < blocks.size(); i++) {
            final BlockPos pos = blocks.get(i);
            if (vs$fitsByte(pos.getX() - origin.getX()) && vs$fitsByte(pos.getY() - origin.getY()) &&
                vs$fitsByte(pos.getZ() - origin.getZ())) {
                if (filtered != null) filtered.add(pos);
            } else if (filtered == null) {
                filtered = new ArrayList<>(blocks.subList(0, i));
            }
        }
        return filtered == null ? blocks : filtered;
    }

    @Unique
    private static boolean vs$fitsByte(final int offset) {
        return offset == (byte) offset;
    }
}
