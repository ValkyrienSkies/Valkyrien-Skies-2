package org.valkyrienskies.mod.mixin.server.world;

import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.world.TerrainCandidateQueue;
import org.valkyrienskies.mod.mixinducks.server.TerrainCandidateSource;

@Mixin(DistanceManager.class)
public abstract class MixinDistanceManager implements TerrainCandidateSource {
    @Unique
    private final TerrainCandidateQueue vs$terrainCandidateQueue = new TerrainCandidateQueue(65536);

    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)V", at = @At("TAIL"))
    private void vs$queueTerrainCandidate(final long chunkPos, final Ticket<?> ticket, final CallbackInfo ci) {
        vs$terrainCandidateQueue.offer(chunkPos);
    }

    @Override
    public TerrainCandidateQueue vs$getTerrainCandidateQueue() {
        return vs$terrainCandidateQueue;
    }
}
