package org.valkyrienskies.mod.client.audio

import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.SoundManager
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import org.joml.Vector3dc

/** Fades out at [distance] blocks instead of the distance in sounds.json. */
class CollisionSoundInstance(
    event: SoundEvent, volume: Float, pitch: Float, position: Vector3dc, private val distance: Int
) : SimpleSoundInstance(
    event, SoundSource.BLOCKS, volume, pitch, SoundInstance.createUnseededRandom(), position.x(), position.y(), position.z()
) {

    override fun resolve(manager: SoundManager): WeighedSoundEvents? {
        val events = super.resolve(manager)
        val found = sound
        if (found !== SoundManager.EMPTY_SOUND && found !== SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            sound = Sound(found.location.toString(), found.volume, found.pitch, found.weight, found.type, found.shouldStream(),
                found.shouldPreload(), distance)
        }
        return events
    }
}
