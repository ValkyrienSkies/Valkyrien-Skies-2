package org.valkyrienskies.mod.compat.swinging_lanterns

import dev.rilith.swinginglanterns.physics.LanternFrameTransform
import net.minecraft.world.level.Level
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType

/**
 * Yes, this is horrible.
 * I have explored ALL other options, this is the ONLY way.
 * Just incase you think you can do it better than me, let me elaborate:
 * 1. You can't access widen or access transform a class owned by another mod
 * 2. You can't use a fake package (e.g. put our compat under `dev.rilith.etc`) because it breaks out of dev for both loaders
 * 3. You can't use an Accessor Mixin with `@Invoke` because `@Coerce` doesn't work in the method signatures, and we target methods that use the private `State` class
 * 4. We _need_ to call these methods, there's no way to reuse existing calls from `SwingingLanternRenderer`, the code is just not in place.
 *
 * Reflection is the only way.
 *
 * On 1.21.1, we can replace this whole compat with just the `MixinSableCompatClientHelper` class.
 * Until then, we have to use this ugly.
 */
object LanternPhysicsBridge {
    private const val OWNER = "dev.rilith.swinginglanterns.client.render.LanternCollisionPhysics"

    private val setMovingFrameHandle: MethodHandle
    private val setMovingFrameContextHandle: MethodHandle
    private val setMovingFrameSpinHandle: MethodHandle
    private val setMovingFrameTransformHandle: MethodHandle

    init {
        val cl = LanternFrameTransform::class.java.classLoader
        val owner = Class.forName(OWNER, false, cl)
        val stateCls = Class.forName("$OWNER\$State", false, cl)
        val lookup = MethodHandles.lookup()

        val d = Double::class.java
        val i = Int::class.java
        val f = Float::class.java
        val obj = Any::class.java

        fun handle(name: String, real: Array<Class<*>>, exposed: Array<Class<*>>): MethodHandle {
            val m = owner.getDeclaredMethod(name, *real)
            m.isAccessible = true
            return lookup.unreflect(m)
                .asType(MethodType.methodType(Void.TYPE, exposed))
        }

        setMovingFrameHandle = handle(
            "setMovingFrame",
            arrayOf(stateCls, d, d, d, d, d, d, d, d, d, d),
            arrayOf(obj, d, d, d, d, d, d, d, d, d, d),
        )
        setMovingFrameContextHandle = handle(
            "setMovingFrameContext",
            arrayOf(stateCls, Level::class.java, Level::class.java, i, f),
            arrayOf(obj, Level::class.java, Level::class.java, i, f),
        )
        setMovingFrameSpinHandle = handle(
            "setMovingFrameSpin",
            arrayOf(stateCls, d, d, d),
            arrayOf(obj, d, d, d),
        )
        setMovingFrameTransformHandle = handle(
            "setMovingFrameTransform",
            arrayOf(stateCls, LanternFrameTransform::class.java),
            arrayOf(obj, LanternFrameTransform::class.java),
        )
    }

    @JvmStatic
    fun setMovingFrame(
        state: Any,
        renderTimeTicks: Double,
        worldX: Double, worldY: Double, worldZ: Double,
        velocityX: Double, velocityY: Double, velocityZ: Double,
        gravityX: Double, gravityY: Double, gravityZ: Double,
    ) {
        setMovingFrameHandle.invoke(
            state, renderTimeTicks, worldX, worldY, worldZ,
            velocityX, velocityY, velocityZ, gravityX, gravityY, gravityZ,
        )
    }

    @JvmStatic
    fun setMovingFrameContext(
        state: Any, virtualWorld: Level?, realWorld: Level?, entityId: Int, partialTick: Float,
    ) {
        setMovingFrameContextHandle.invoke(state, virtualWorld, realWorld, entityId, partialTick)
    }

    @JvmStatic
    fun setMovingFrameSpin(state: Any, spinX: Double, spinY: Double, spinZ: Double) {
        setMovingFrameSpinHandle.invoke(state, spinX, spinY, spinZ)
    }

    @JvmStatic
    fun setMovingFrameTransform(state: Any, transform: LanternFrameTransform?) {
        setMovingFrameTransformHandle.invoke(state, transform)
    }
}
