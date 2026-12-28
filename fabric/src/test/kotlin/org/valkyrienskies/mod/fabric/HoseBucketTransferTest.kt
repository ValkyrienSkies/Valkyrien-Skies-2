package org.valkyrienskies.mod.fabric

import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.world.VsiFluidBucket
import org.valkyrienskies.mod.fabric.compat.create.HoseBucketTransfer

class HoseBucketTransferTest {
    private class Bucket : VsiFluidBucket {
        var commits = 0
        var cancellations = 0

        override fun commit() {
            commits++
        }

        override fun close() {
            cancellations++
        }
    }

    @Test
    fun `committing a nested transfer waits for the outer decision`() {
        for (accept in listOf(true, false)) {
            val bucket = Bucket()
            Transaction.openOuter().use { outer ->
                outer.openNested().use { nested ->
                    HoseBucketTransfer(bucket, nested)
                    nested.commit()
                }
                assertEquals(0, bucket.commits)
                assertEquals(0, bucket.cancellations)
                if (accept) outer.commit()
            }
            assertEquals(if (accept) 1 else 0, bucket.commits)
            assertEquals(if (accept) 0 else 1, bucket.cancellations)
        }
    }

    @Test
    fun `aborting a simulation immediately releases the bucket`() {
        val bucket = Bucket()
        Transaction.openOuter().use { outer ->
            outer.openNested().use { nested -> HoseBucketTransfer(bucket, nested) }
            assertEquals(1, bucket.cancellations)
            outer.commit()
        }
        assertEquals(1, bucket.cancellations)
        assertEquals(0, bucket.commits)
    }
}
