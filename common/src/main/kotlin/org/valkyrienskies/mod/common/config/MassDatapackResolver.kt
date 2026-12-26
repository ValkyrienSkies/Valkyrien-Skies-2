package org.valkyrienskies.mod.common.config

import com.google.gson.Gson
import com.google.gson.JsonElement
import net.minecraft.core.BlockPos
import net.minecraft.core.HolderSet
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.tags.TagKey
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.FlowingFluid
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.shapes.VoxelShape
import org.jetbrains.annotations.ApiStatus
import org.joml.Vector3d
import org.joml.primitives.AABBi
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.physics.blockstates.BoxesBlockShape
import org.valkyrienskies.core.api.physics.blockstates.CollisionPoint
import org.valkyrienskies.core.api.physics.blockstates.FluidBoundaryShape
import org.valkyrienskies.core.api.physics.blockstates.FluidBoundarySolidState
import org.valkyrienskies.core.api.physics.blockstates.LiquidState
import org.valkyrienskies.core.api.physics.blockstates.SolidBlockShape
import org.valkyrienskies.core.internal.physics.blockstates.VsiBlockState
import org.valkyrienskies.core.internal.world.chunks.VsiBlockType
import org.valkyrienskies.mod.api_impl.events.RegisterBlockStateEventImpl
import org.valkyrienskies.mod.client.ClientBlockInfo
import org.valkyrienskies.mod.common.BlockStateInfoProvider
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.fluid.ClientFluidTypes
import org.valkyrienskies.mod.common.networking.PacketSyncBlockStateInfo
import org.valkyrienskies.mod.common.util.MinecraftPlayer
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.mixin.accessors.world.level.block.SlabBlockAccessor
import org.valkyrienskies.mod.mixin.accessors.world.level.block.StairBlockAccessor
import org.valkyrienskies.mod.util.logger
import java.util.Optional
import kotlin.math.roundToInt

private data class VSBlockStateInfo(
    val id: ResourceLocation,
    val priority: Int,
    val mass: Double,
    val friction: Double,
    val elasticity: Double,
    val hardness: Double?,
    val type: VsiBlockType?,
    val noCollision: Boolean?,
    val fluidBoundary: String?,
    val fluidMixingGroup: String?,
)

object MassDatapackResolver : BlockStateInfoProvider {
    private val map = hashMapOf<ResourceLocation, VSBlockStateInfo>()
    private val mcBlockStateToVs: MutableMap<BlockState, VsiBlockState> = HashMap()
    private val liquidIdToFlowingFluid: MutableMap<Int, FlowingFluid?> = HashMap()
    private var cachedFluidTypes: Map<Int, String>? = null

    val blockStateData: Collection<VsiBlockState> = mcBlockStateToVs.values

    val loader get() = VSMassDataLoader()

    override val priority: Int
        get() = 100

    override fun getBlockStateMass(blockState: BlockState): Double? =
        map[BuiltInRegistries.BLOCK.getKey(blockState.block)]?.mass

    fun getBlockStateFriction(blockState: BlockState): Double? =
        map[BuiltInRegistries.BLOCK.getKey(blockState.block)]?.friction

    internal fun physicsOnlyShape(state: BlockState, level: BlockGetter, pos: BlockPos): VoxelShape? {
        if (!state.isSolid || !state.getCollisionShape(level, pos).isEmpty ||
            map[BuiltInRegistries.BLOCK.getKey(state.block)]?.noCollision == true) return null
        return state.getShape(level, pos)
    }

    fun getBlockStateElasticity(blockState: BlockState): Double? =
        map[BuiltInRegistries.BLOCK.getKey(blockState.block)]?.elasticity

    fun getBlockStateHardness(blockState: BlockState): Double? =
        map[BuiltInRegistries.BLOCK.getKey(blockState.block)]?.hardness ?: try {
            blockState.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toDouble()
        } catch (exception: Exception) {
            logger.warn("Could not read hardness for $blockState during block registration", exception)
            null
        }

    override fun getBlockStateType(blockState: BlockState): VsiBlockType? {
        val vsState = mcBlockStateToVs[blockState] ?: return null
        return vsCore.blockTypes.getType(vsState)
    }

    internal fun shipAirCell(state: BlockState): Boolean? {
        val solid = mcBlockStateToVs[state]?.solidState ?: return null
        return when ((solid as? FluidBoundarySolidState)?.fluidBoundary) {
            null, FluidBoundaryShape.CLOSED -> false
            FluidBoundaryShape.OPEN -> true
            else -> null
        }
    }

    fun getLiquidStateId(blockState: BlockState): Int? =
        getBlockStateType(blockState)?.let(vsCore.blockTypes::getLiquidStateId)

    fun getFlowingFluid(liquidStateId: Int): FlowingFluid? {
        if (liquidIdToFlowingFluid.containsKey(liquidStateId)) {
            return liquidIdToFlowingFluid[liquidStateId]
        }
        val fluid = mcBlockStateToVs.entries.firstNotNullOfOrNull { (blockState, vsState) ->
            val blockType =
                vsCore.blockTypes.getType(vsState) ?: return@firstNotNullOfOrNull null
            if (vsCore.blockTypes.getLiquidStateId(blockType) == liquidStateId) {
                blockState.fluidState.type as? FlowingFluid
            } else {
                null
            }
        }
        liquidIdToFlowingFluid[liquidStateId] = fluid
        return fluid
    }

    fun getFlowingFluid(liquidStateId: Int, clientSide: Boolean): FlowingFluid? =
        if (clientSide) ClientFluidTypes.get(liquidStateId) else getFlowingFluid(liquidStateId)

    internal fun fluidTypesForClient(): Map<Int, String> {
        cachedFluidTypes?.let { return it }
        val types = mutableMapOf<Int, String>()
        for ((state, vsState) in mcBlockStateToVs) {
            val fluid = state.fluidState.type as? FlowingFluid ?: continue
            val blockType = vsCore.blockTypes.getType(vsState) ?: continue
            val id = vsCore.blockTypes.getLiquidStateId(blockType) ?: continue
            types[id] = BuiltInRegistries.FLUID.getKey(fluid.source).toString()
        }
        return types.toMap().also { cachedFluidTypes = it }
    }

    var registeredBlocks = false
        private set

    class VSMassDataLoader : SimpleJsonResourceReloadListener(Gson(), "vs_mass") {
        private val tags = mutableListOf<VSBlockStateInfo>()

        override fun apply(
            objects: MutableMap<ResourceLocation, JsonElement>?,
            resourceManager: ResourceManager?,
            profiler: ProfilerFiller?
        ) {
            map.clear()
            tags.clear()
            objects?.forEach { (location, element) ->
                try {
                    if (element.isJsonArray) {
                        element.asJsonArray.forEach { element1: JsonElement ->
                            parse(element1, location)
                        }
                    } else if (element.isJsonObject) {
                        parse(element, location)
                    } else throw IllegalArgumentException()
                } catch (e: Exception) {
                    logger.error(e)
                }
            }
        }

        init {
            VSGameEvents.tagsAreLoaded.on { _, _ ->
                tags.forEach { tagInfo ->
                    val tag: Optional<HolderSet.Named<Block>>? =
                        BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, tagInfo.id))
                    if (tag != null) {

                        if (!tag.isPresent) {
                            logger.warn("No specified tag '${tagInfo.id}' doesn't exist!")
                            return@forEach
                        }

                        tag.get().forEach {
                            add(
                                VSBlockStateInfo(
                                    BuiltInRegistries.BLOCK.getKey(it.value()), tagInfo.priority, tagInfo.mass, tagInfo.friction,
                                    tagInfo.elasticity, tagInfo.hardness, tagInfo.type, tagInfo.noCollision, tagInfo.fluidBoundary, tagInfo.fluidMixingGroup
                                )
                            )
                        }
                    }
                }
            }
        }

        // so why does this exist? cus for some reason initializes their tags after all the other things
        // idk why, so we note them down and use them later
        private fun addToBeAddedTags(tag: VSBlockStateInfo) {
            tags.add(tag)
        }

        private fun add(info: VSBlockStateInfo) {
            if (map.containsKey(info.id)) {
                if (map[info.id]!!.priority < info.priority) {
                    map[info.id] = info
                }
            } else {
                map[info.id] = info
            }
        }

        private fun parse(element: JsonElement, origin: ResourceLocation) {
            val tag = element.asJsonObject["tag"]?.asString
            val weight = element.asJsonObject["mass"]?.asDouble ?: VSGameConfig.SERVER.defaultBlockMass
            val friction = element.asJsonObject["friction"]?.asDouble ?: VSGameConfig.SERVER.defaultBlockFriction
            val elasticity = element.asJsonObject["elasticity"]?.asDouble ?: VSGameConfig.SERVER.defaultBlockElasticity
            val hardness = element.asJsonObject["hardness"]?.asDouble

            val priority = element.asJsonObject["priority"]?.asInt ?: decideDefaultPriority(origin)

            val noCollision = element.asJsonObject["no_collision"]?.asBoolean ?: false
            val fluidBoundary = element.asJsonObject["fluid_boundary"]?.asString
            require(fluidBoundary == null || fluidBoundary in setOf("shape", "open", "closed")) {
                "fluid_boundary must be shape, open, or closed in $origin"
            }
            val fluidMixingGroup = element.asJsonObject["fluid_mixing_group"]?.asString?.let {
                require(it.isNotBlank()) { "fluid_mixing_group must not be blank in $origin" }
                ResourceLocation(it).toString()
            }

            if (tag != null) {
                addToBeAddedTags(VSBlockStateInfo(ResourceLocation(tag), priority, weight, friction, elasticity, hardness, null, noCollision, fluidBoundary, fluidMixingGroup))
            } else {
                val block = element.asJsonObject["block"]?.asString
                    ?: throw IllegalArgumentException("No block or tag in file $origin")

                add(VSBlockStateInfo(ResourceLocation(block), priority, weight, friction, elasticity, hardness, null, noCollision, fluidBoundary, fluidMixingGroup))
            }
        }
    }

    fun decideDefaultPriority(resourceLocation: ResourceLocation) = when {
        resourceLocation.namespace.equals(ValkyrienSkiesMod.MOD_ID) -> 50
        resourceLocation.namespace.equals("custom") -> 1000
        else -> 100
    }

    /**
     * This is mostly an internal function, not meant for public use.
     * If however, you absolutely _need_ it to generate some stair collision shapes,
     * then it is left public.
     *
     * @see generateShapeFromVoxel
     */
    @JvmStatic
    fun generateStairCollisionShapes(stairShapes: Array<VoxelShape>): Map<VoxelShape, SolidBlockShape> {
        val testPoints = listOf(
            CollisionPoint(.25f, .25f, .25f, .25f),
            CollisionPoint(.25f, .25f, .75f, .25f),
            CollisionPoint(.25f, .75f, .25f, .25f),
            CollisionPoint(.25f, .75f, .75f, .25f),
            CollisionPoint(.75f, .25f, .25f, .25f),
            CollisionPoint(.75f, .25f, .75f, .25f),
            CollisionPoint(.75f, .75f, .25f, .25f),
            CollisionPoint(.75f, .75f, .75f, .25f),
        )

        val testBoxes = listOf(
            AABBi(0, 0, 0, 7, 7, 7),
            AABBi(0, 0, 8, 7, 7, 15),
            AABBi(0, 8, 0, 7, 15, 7),
            AABBi(0, 8, 8, 7, 15, 15),
            AABBi(8, 0, 0, 15, 7, 7),
            AABBi(8, 0, 8, 15, 7, 15),
            AABBi(8, 8, 0, 15, 15, 7),
            AABBi(8, 8, 8, 15, 15, 15),
        )

        val map: MutableMap<VoxelShape, SolidBlockShape> = HashMap()
        stairShapes.forEach { stairShape ->
            val points: MutableList<CollisionPoint> = ArrayList()
            val positiveBoxes: MutableList<AABBic> = ArrayList()
            val negativeBoxes: MutableList<AABBic> = ArrayList()

            testPoints.forEachIndexed { index, testPoint ->
                var added = false
                stairShape.forAllBoxes { minX, minY, minZ, maxX, maxY, maxZ ->
                    if (testPoint.x in minX .. maxX && testPoint.y in minY .. maxY && testPoint.z in minZ .. maxZ) {
                        points.add(testPoint)
                        added = true
                        return@forAllBoxes
                    }
                }
                if (added) {
                    positiveBoxes.add(testBoxes[index])
                } else {
                    negativeBoxes.add(testBoxes[index])
                }
            }

            val collisionShape = vsCore.newSolidStateBoxesShapeBuilder()
                .addCollisionPoints(points)
                .addPositiveBoxes(vsCore.solidShapeUtils.mergeBoxes(positiveBoxes))
                .addNegativeBoxes(vsCore.solidShapeUtils.mergeBoxes(negativeBoxes))
                .build()

            map[stairShape] = collisionShape
        }
        return map
    }

    @JvmStatic
    fun generateShapeFromVoxel(voxelShape: VoxelShape): BoxesBlockShape? {
        val posBoxes = ArrayList<AABBic>()
        var failed = false
        var maxBoxesToTest = 20
        voxelShape.forAllBoxes { minX, minY, minZ, maxX, maxY, maxZ ->
            if (failed) {
                return@forAllBoxes
            }
            val lodMinX = (minX * 16).roundToInt()
            val lodMinY = (minY * 16).roundToInt()
            val lodMinZ = (minZ * 16).roundToInt()
            val lodMaxX = ((maxX * 16).roundToInt() - 1)
            val lodMaxY = ((maxY * 16).roundToInt() - 1)
            val lodMaxZ = ((maxZ * 16).roundToInt() - 1)
            if (lodMinX !in 0..15 || lodMinY !in 0..15 || lodMinZ !in 0..15 || lodMaxX !in 0..15 || lodMaxY !in 0..15 || lodMaxZ !in 0..15) {
                // Out of range
                failed = true
                return@forAllBoxes
            } else {
                posBoxes.add(
                    AABBi(lodMinX, lodMinY, lodMinZ, lodMaxX, lodMaxY, lodMaxZ)
                )
            }
            if (maxBoxesToTest == 0) {
                failed = true
            } else {
                maxBoxesToTest--
            }
        }
        return if (!failed) {
            try {
                vsCore.solidShapeUtils.generateShapeFromBoxes(posBoxes)
            } catch (ex: IllegalArgumentException) {
                println("WTF ERROR WHILE PROCESSING $voxelShape")
                null
            }
        } else {
            null
        }
    }

    /**
     * This is left public so it can be used in [org.valkyrienskies.mod.mixin.server.MixinMinecraftServer].
     *
     * It is **not recommended** to call this yourself!
     */
    fun registerAllBlockStates(blockStates: Iterable<BlockState>) {
        val fullLodBoundingBox = AABBi(0, 0, 0, 15, 15, 15)
        val fullBlockCollisionPoints = listOf(
            CollisionPoint(.25f, .25f, .25f, .25f),
            CollisionPoint(.25f, .25f, .75f, .25f),
            CollisionPoint(.25f, .75f, .25f, .25f),
            CollisionPoint(.25f, .75f, .75f, .25f),
            CollisionPoint(.75f, .25f, .25f, .25f),
            CollisionPoint(.75f, .25f, .75f, .25f),
            CollisionPoint(.75f, .75f, .25f, .25f),
            CollisionPoint(.75f, .75f, .75f, .25f),
        )
        val fullBlockCollisionShape = vsCore.newSolidStateBoxesShapeBuilder()
            .addCollisionPoints(fullBlockCollisionPoints)
            .addPositiveBox(fullLodBoundingBox)
            .build()

        // A dummy world used to get the VoxelShape for each block state
        val cableBus = BuiltInRegistries.BLOCK.getOptional(ResourceLocation("ae2", "cable_bus")).orElse(null)
        val cableShape = Block.box(6.0, 6.0, 6.0, 10.0, 10.0, 10.0)
        val dummyBlockGetter = object: BlockGetter {
            override fun getHeight(): Int = 255

            override fun getMinBuildHeight(): Int = 0

            override fun getBlockEntity(blockPos: BlockPos): BlockEntity? = null

            override fun getBlockState(blockPos: BlockPos): BlockState = Blocks.VOID_AIR.defaultBlockState()

            override fun getFluidState(blockPos: BlockPos): FluidState = Fluids.EMPTY.defaultFluidState()
        }

        // Create a map of common VoxelShape to Lod1SolidCollisionShape
        val voxelShapeToCollisionShapeMap = generateStairCollisionShapes(
            StairBlockAccessor.getTopShapes() + StairBlockAccessor.getBottomShapes() + SlabBlockAccessor.getBottomAABB() + SlabBlockAccessor.getTopAABB()
        )

        val generatedCollisionShapesMap = HashMap<VoxelShape, SolidBlockShape?>()
        val fluidBoundaries = HashMap<VoxelShape, FluidBoundaryShape>()
        val liquidMaterialToDensityMap: HashMap<Fluid, Pair<Double, Double>> = hashMapOf(Fluids.WATER to Pair(1000.0, 0.3), Fluids.LAVA to Pair(10000.0, 1.0), Fluids.FLOWING_WATER to Pair(1000.0, 0.3), Fluids.FLOWING_LAVA to Pair(10000.0, 1.0))

        val fluidStateToBlockTypeMap = HashMap<FluidState, LiquidState>()

        // Get the id of the fluid state/create a new fluid state if necessary
        fun getFluidState(fluidState: FluidState): LiquidState {
            val cached = fluidStateToBlockTypeMap[fluidState]
            if (cached != null) return cached
            // Treat source fluids as full blocks in VS physics registration.
            val maxY = if (fluidState.isSource) {
                15
            } else {
                ((fluidState.ownHeight * 16.0).roundToInt() - 1).coerceIn(0, 15)
            }
            val fluidBox = AABBi(0, 0, 0, 15, maxY, 15)
            val material = (fluidState.type as? FlowingFluid)?.source ?: fluidState.type
            val materialKey = BuiltInRegistries.FLUID.getKey(material).toString()
            val materialBlock = BuiltInRegistries.BLOCK.getKey(material.defaultFluidState().createLegacyBlock().block)
            val materialInfo = map[materialBlock]
            val mixingGroup = materialInfo?.fluidMixingGroup ?: materialKey
            val (density, dragCoefficient) = liquidMaterialToDensityMap[material] ?: Pair(
                materialInfo?.mass ?: VSGameConfig.SERVER.defaultBlockMass,
                materialInfo?.friction ?: VSGameConfig.SERVER.defaultBlockFriction
            )
            return vsCore.newLiquidStateBuilder()
                .materialKey(materialKey)
                .mixingGroup(mixingGroup)
                .boxShape(fluidBox)
                .density(density)
                .dragCoefficient(dragCoefficient)
                .velocity(Vector3d())
                .build()
                .also { fluidStateToBlockTypeMap[fluidState] = it }
        }


        blockStates.forEach { blockState: BlockState ->
            val vsBlockState: VsiBlockState
            if (blockState.isAir) {
                vsBlockState = vsCore.blockTypes.airState
            } else {
                vsBlockState = if (blockState.liquid()) { //TODO: This is also deprecated. I could check if the blockState is wet and not waterlogged but couldn't be sure if that's what this is for.
                    VsiBlockState(null, getFluidState(blockState.fluidState))
                } else {
                    val staticShape = if (blockState.isSolid) {
                        blockState.getShape(dummyBlockGetter, BlockPos.ZERO)
                    } else {
                        blockState.getCollisionShape(dummyBlockGetter, BlockPos.ZERO)
                    }
                    val voxelShape = if (staticShape.isEmpty && blockState.block === cableBus) cableShape else staticShape

                    var collisionShape: SolidBlockShape = if (voxelShapeToCollisionShapeMap.contains(voxelShape)) {
                        voxelShapeToCollisionShapeMap[voxelShape]!!
                    } else if (generatedCollisionShapesMap.contains(voxelShape)) {
                        if (generatedCollisionShapesMap[voxelShape] != null) {
                            generatedCollisionShapesMap[voxelShape]!!
                        } else {
                            fullBlockCollisionShape
                        }
                    } else {
                        val generated = generateShapeFromVoxel(voxelShape)
                        generatedCollisionShapesMap[voxelShape] = generated
                        generated ?: fullBlockCollisionShape
                    }

                    val vsBlockStateInfo = map[BuiltInRegistries.BLOCK.getKey(blockState.block)]
                    val fluidBoundary = when (vsBlockStateInfo?.fluidBoundary) {
                        "open" -> FluidBoundaryShape.OPEN
                        "closed" -> FluidBoundaryShape.CLOSED
                        else -> try {
                            val shape = blockState.getShape(dummyBlockGetter, BlockPos.ZERO)
                            fluidBoundaries.getOrPut(shape) { FluidBoundaryRegistration.fromShape(shape) }
                        } catch (exception: Exception) {
                            logger.warn("Could not resolve fluid boundary for $blockState; using a closed boundary", exception)
                            FluidBoundaryShape.CLOSED
                        }
                    }

                    // If noCollision is set to true in datapack, force it to have no collision shape
                    if (vsBlockStateInfo?.noCollision ?: false) {
                        // Won't ever be null with an empty list
                        collisionShape = vsCore.solidShapeUtils.generateShapeFromBoxes(mutableListOf())!!
                    }

                    // Create new solid block state
                    var solidState = vsCore.newSolidStateBuilder()
                        .shape(collisionShape)
                        .fluidBoundary(fluidBoundary.takeUnless {
                            it == FluidBoundaryShape.CLOSED && !voxelShape.isEmpty && vsBlockStateInfo?.noCollision != true
                        })
                        .elasticity(vsBlockStateInfo?.elasticity ?: VSGameConfig.SERVER.defaultBlockElasticity)
                        .friction(vsBlockStateInfo?.friction ?: VSGameConfig.SERVER.defaultBlockFriction)
                        .hardness(getBlockStateHardness(blockState) ?: VSGameConfig.SERVER.defaultBlockHardness)
                        .build()

                    val fluidState = if (!blockState.fluidState.isEmpty) {
                        getFluidState(blockState.fluidState)
                    } else {
                        null
                    }

                    VsiBlockState(solidState, fluidState)

                }
            }
            mcBlockStateToVs[blockState] = vsBlockState
        }

        runRegisterBlockStateEvent()
        registeredBlocks = true
        BlockStateInfo.invalidateCache()
    }

    /**
     * For internal use only, used to sync blockstate info from server to client and should not be called otherwise.
     */
    @ApiStatus.Internal
    fun syncBlockStates(player: MinecraftPlayer) {
        logger.info("Syncing ${mcBlockStateToVs.size} blockstates to ${player.uuid}")
        with(vsCore.simplePacketNetworking) {
            val resourceLoc2VS: Map<String, ClientBlockInfo> =
                mcBlockStateToVs.entries.associate { (blockState, vsState) ->
                    val id = BuiltInRegistries.BLOCK.getKey(blockState.block)
                    val clientInfo = ClientBlockInfo(
                        getBlockStateMass(blockState) ?: VSGameConfig.SERVER.defaultBlockMass,
                        vsState.solidState?.friction ?: VSGameConfig.SERVER.defaultBlockFriction,
                        vsState.solidState?.elasticity ?: VSGameConfig.SERVER.defaultBlockElasticity,
                    )
                    id.toString() to clientInfo
                }.toMap()

            PacketSyncBlockStateInfo(resourceLoc2VS, fluidTypesForClient()).sendToClient(player)
        }
    }

    @ApiStatus.Internal
    fun clearBlockStates(player: MinecraftPlayer) {
        logger.info("Clearing synced blockstates from ${player.uuid}")
        with(vsCore.simplePacketNetworking) {
            PacketSyncBlockStateInfo(HashMap(), fluidTypesForClient()).sendToClient(player)
        }
    }

    private fun runRegisterBlockStateEvent() {
        val event = RegisterBlockStateEventImpl()
        ValkyrienSkiesMod.api.registerBlockStateEvent.emit(event)
        mcBlockStateToVs.putAll(event.toRegister)
        event.tireSurfaces.forEach { (state, surface) ->
            val previous = mcBlockStateToVs[state] ?: return@forEach
            val solid = previous.solidState ?: return@forEach
            val updated = vsCore.newSolidStateBuilder()
                .shape(solid.shape).elasticity(solid.elasticity).friction(solid.friction).hardness(solid.hardness)
                .fluidBoundary((solid as? FluidBoundarySolidState)?.fluidBoundary)
                .tireSurface(surface).build()
            mcBlockStateToVs[state] = VsiBlockState(updated, previous.liquidState, previous.displacementState)
        }
        liquidIdToFlowingFluid.clear()
        cachedFluidTypes = null
    }

    private val logger by logger()

}
