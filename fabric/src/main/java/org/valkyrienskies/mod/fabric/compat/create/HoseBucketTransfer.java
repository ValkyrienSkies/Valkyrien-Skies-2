package org.valkyrienskies.mod.fabric.compat.create;

import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.fabric.api.transfer.v1.transaction.base.SnapshotParticipant;
import org.valkyrienskies.core.internal.world.VsiFluidBucket;

public final class HoseBucketTransfer extends SnapshotParticipant<VsiFluidBucket> {
    private final VsiFluidBucket bucket;

    public HoseBucketTransfer(final VsiFluidBucket bucket, final TransactionContext transaction) {
        this.bucket = bucket;
        try {
            updateSnapshots(transaction);
        } catch (RuntimeException | Error e) {
            bucket.close();
            throw e;
        }
    }

    @Override
    protected VsiFluidBucket createSnapshot() {
        return bucket;
    }

    @Override
    protected void readSnapshot(final VsiFluidBucket snapshot) {
        snapshot.close();
    }

    @Override
    protected void onFinalCommit() {
        bucket.commit();
    }
}
