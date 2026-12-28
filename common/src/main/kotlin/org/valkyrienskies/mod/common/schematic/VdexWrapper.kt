package org.valkyrienskies.mod.common.schematic

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.phys.AABB
import org.joml.Quaterniond
import org.joml.Quaterniondc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.Vector3i
import org.slf4j.LoggerFactory
import org.valkyrienskies.core.api.event.RegisteredListener
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.internal.joints.VSD6Joint
import org.valkyrienskies.core.internal.joints.VSDistanceJoint
import org.valkyrienskies.core.internal.joints.VSFixedJoint
import org.valkyrienskies.core.internal.joints.VSGearJoint
import org.valkyrienskies.core.internal.joints.VSJoint
import org.valkyrienskies.core.internal.joints.VSJointPose
import org.valkyrienskies.core.internal.joints.VSPrismaticJoint
import org.valkyrienskies.core.internal.joints.VSRackAndPinionJoint
import org.valkyrienskies.core.internal.joints.VSRevoluteJoint
import org.valkyrienskies.core.internal.joints.VSSphericalJoint
import org.valkyrienskies.core.internal.joints.VSSpringJoint
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.assembly.ICopyableAttachment
import org.valkyrienskies.mod.common.assembly.ICopyableBlock
import org.valkyrienskies.mod.common.assembly.ICopyableEntity
import org.valkyrienskies.mod.common.assembly.MovedBlockEntityTags
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.debug.ShipDebugService
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.safeRenameTo
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.GameToPhysicsAdapter
import org.valkyrienskies.mod.common.util.floorToInt
import org.valkyrienskies.mod.common.util.toBlockPos
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.common.yRange
import org.valkyrienskies.mod.util.EntityStructureProcessor
import org.valkyrienskies.mod.util.StructureTemplateFillFromVoxelSet
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.UUID

object VdexWrapper {
    private val logger = LoggerFactory.getLogger(VdexWrapper::class.java)
    private const val PASTE_TIMEOUT_TICKS = 1200

    fun getSchematicDirectory(server: MinecraftServer): Path {
        val worldDir = server.getWorldPath(LevelResource.ROOT)
        val schematicsDir = worldDir.resolve("schematics")
        Files.createDirectories(schematicsDir)
        return schematicsDir
    }

    /**
     * When the exceptions are thrown:
     * - [FileNotFoundException] occurs if no VDex file was found in the schematic folder with the [filename].
     * - [InvalidPathException] occurs if the [filename] contains illegal characters.
     * - [IllegalStateException] occurs if the file was located, but was not a valid VDex file
     */
    @Throws(FileNotFoundException::class, InvalidPathException::class, IllegalStateException::class)
    fun loadShipRaw(level: ServerLevel, filename: String): VdexData {
        val schematicsDir = getSchematicDirectory(level.server)
        val filePath = schematicsDir.resolve("$filename.vdex")
        return VdexIO.read(filePath)
    }

    /**
     * Returned component is null if the loading was successful, otherwise it will be the error message (translatable).
     *
     * @param loadEntities Whether to paste in entities that were saved with the schematic. Note that this includes entities like Create Contraptions.
     * @param additionalProcessors Pass in additional structure processors to do things like: Remove items from containers, Remove "unsafe" NBT from blocks/block entities/entities/items, Modify NBT data of particular blocks/block entities/entities/items, etc
     */
    fun loadShip(level: ServerLevel, position: Vector3d, filename: String, rotation: Quaterniondc = Quaterniond(), loadEntities: Boolean = true, additionalProcessors: List<StructureProcessor> = listOf()): Component? {
        val schematicsDir = getSchematicDirectory(level.server)

        val schem: VdexData = try {
            val filePath = schematicsDir.resolve("$filename.vdex")
            VdexIO.read(filePath)
        } catch (e: FileNotFoundException) {
            return Component.translatable("command.valkyrienskies.schematic.load.fail.no_such_file", filename)
        } catch (e: InvalidPathException) {
            // I don't think this exception is actually possible,
            // since brigadier already checks for special characters
            // But I'll keep it just in case
            return Component.translatable("command.valkyrienskies.schematic.load.fail.invalid_path", filename)
        } catch (e: IllegalStateException) {
            return Component.translatable("command.valkyrienskies.schematic.load.fail.not_vdex", filename)
        }

        // Vector3dc because we don't want to mutate this as we go along
        val pastePos: Vector3dc = position
        val pasteRot = rotation

        // Used for joints
        val indexToShip = mutableMapOf<Int, ServerShip>()

        // Used for ICopyableBlocks
        val oldIdToNewShip = mutableMapOf<Long, ServerShip>()
        val oldIdToOldCenter = mutableMapOf<Long, Vector3dc>()

        val shipsNeedingAttachmentLoad = Long2ObjectOpenHashMap<ByteArray>()
        val templates = mutableMapOf<Long, StructureTemplate>()
        val origins = mutableMapOf<Long, BlockPos>()

        // Assemble all the ships and store their new ids
        // This does not paste their structure data just yet
        schem.metadata.ships.forEachIndexed { index, vdexShipEntry ->
            val worldPos = Vector3d(vdexShipEntry.relativePos)
                .rotate(pasteRot)
                .add(pastePos)

            val worldRot = Quaterniond(pasteRot)
                .mul(Quaterniond(vdexShipEntry.relativeRot))

            val ship = level.shipObjectWorld.createNewShipAtBlock(
                worldPos.floorToInt(),
                false,
                vdexShipEntry.scale,
                level.dimensionId
            )

            indexToShip[index] = ship
            oldIdToNewShip[vdexShipEntry.previousId] = ship
            oldIdToOldCenter[vdexShipEntry.previousId] = vdexShipEntry.previousCenter

            ShipDebugService.markCreated(level.server, ship, null)

            val template = schem.nbtData[vdexShipEntry.nbtFile]?.let { tag ->
                StructureTemplate().also { it.load(level.holderLookup(Registries.BLOCK), tag) }
            }
            val pivot = template?.let {
                val origin = templateOrigin(level, ship, it)
                templates[vdexShipEntry.previousId] = it
                origins[vdexShipEntry.previousId] = origin
                vdexShipEntry.templatePivot?.let { local -> Vector3d(local).add(origin.x.toDouble(), origin.y.toDouble(), origin.z.toDouble()) }
            }

            ship.isStatic = vdexShipEntry.isStatic
            ship.safeRenameTo(level, vdexShipEntry.name)
            ship.unsafeSetTransform(
                vsCore.newBodyTransform(
                    worldPos,
                    worldRot,
                    Vector3d(vdexShipEntry.scale),
                    pivot ?: ship.transform.positionInModel
                )
            )

            if (vdexShipEntry.attachedData.isNotEmpty()) {
                shipsNeedingAttachmentLoad.put(ship.id, vdexShipEntry.attachedData)
            }
        }

        val blocksToProcess: MutableMap<Long, List<StructureTemplate.StructureBlockInfo>> = mutableMapOf()
        val entitiesToProcess: MutableMap<Long, List<StructureTemplate.StructureEntityInfo>> = mutableMapOf()
        // Place the structures
        schem.metadata.ships.forEach { vdexShipEntry ->
            val ship = oldIdToNewShip[vdexShipEntry.previousId] ?: return@forEach
            val template = templates[vdexShipEntry.previousId] ?: return@forEach
            val cornerOfShip = origins.getValue(vdexShipEntry.previousId)

            val settings = StructurePlaceSettings()
            val shipBlocksToProcess = mutableListOf<StructureTemplate.StructureBlockInfo>()
            val shipEntitiesToProcess = mutableListOf<StructureTemplate.StructureEntityInfo>()

            settings.isIgnoreEntities = !loadEntities
            additionalProcessors.forEach { processor ->
                settings.addProcessor(processor)
            }
            settings.addProcessor(DelayedICopyableProcessor(shipBlocksToProcess, shipEntitiesToProcess))
            settings.rotationPivot = cornerOfShip
            template.placeInWorld(level, cornerOfShip, cornerOfShip, settings, level.random, Block.UPDATE_CLIENTS)
            blocksToProcess[ship.id] = shipBlocksToProcess
            entitiesToProcess[ship.id] = shipEntitiesToProcess
        }

        val oldJointIdsToNewJoints = mutableMapOf<Int, VSJoint>()
        schem.metadata.constraints.forEach { pair ->
            val joint = pair.joint
            val meta = pair.metadata

            val ship0 = indexToShip[meta.shipIndex0] ?: return@forEach
            val ship1 = indexToShip[meta.shipIndex1] ?: return@forEach

            val newPos0 = ship0.shipAABB?.center(Vector3d())?.add(meta.position0offset, Vector3d()) ?: return@forEach
            val newRot0 = joint.pose0.rot

            val newPos1 = ship1.shipAABB?.center(Vector3d())?.add(meta.position1offset, Vector3d()) ?: return@forEach
            val newRot1 = joint.pose1.rot

            val newId0 = ship0.id
            val newId1 = ship1.id

            // Absolutely hideous
            val newJoint = when (joint) {
                is VSFixedJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSDistanceJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSSpringJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSPrismaticJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSSphericalJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSRevoluteJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSGearJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSRackAndPinionJoint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                is VSD6Joint -> joint.copy(shipId0 = newId0, shipId1 = newId1, pose0 = VSJointPose(newPos0, newRot0), pose1 = VSJointPose(newPos1, newRot1))
                else -> {
                    return Component.translatable("command.valkyrienskies.schematic.load.fail.bad_joint_type", joint::class.simpleName)
                }
            }

            // old schematic data, discard joint since we can't handle it properly
            if (pair.previousId == -1) return@forEach

            oldJointIdsToNewJoints[pair.previousId] = newJoint.serialized()
        }

        val extensions = VdexExtensions.all()
        finishPasteWhenReady(level, blocksToProcess.keys, oldJointIdsToNewJoints) { remaining, oldJointIdsToNewIds ->
            oldIdToNewShip.values.removeIf { it.id !in remaining }
            origins.keys.retainAll(oldIdToNewShip.keys)
            val oldIdToNewId = oldIdToNewShip.mapValues { it.value.id }
            val newCenters = oldIdToNewShip.values.toList().centerPositions(level)

            val centerMigrate = oldIdToNewShip.mapValues { (oldId, newShip) ->
                Vector3d(oldIdToOldCenter.getValue(oldId)) to newCenters.getValue(newShip.id)
            }

            for ((shipId, blockInfos) in blocksToProcess) {
                if (shipId !in remaining) continue
                for (blockInfo in blockInfos) {
                    val pos = blockInfo.pos
                    val state = level.getBlockState(pos)
                    if (state.block !== blockInfo.state.block || state.block !is ICopyableBlock) continue

                    try {
                        val be = level.getBlockEntity(pos)
                        var tag = blockInfo.nbt?.copy()

                        tag = (state.block as ICopyableBlock).onPaste(
                            level, pos, state, oldIdToNewId, centerMigrate, oldJointIdsToNewIds, tag
                        ) ?: tag

                        if (be != null && tag != null) {
                            tag.putInt("x", pos.x)
                            tag.putInt("y", pos.y)
                            tag.putInt("z", pos.z)
                            MovedBlockEntityTags.loadDeferred(be, tag)
                            be.setChanged()
                            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS)
                        }
                    } catch (e: Exception) {
                        logger.error("Failed to paste {} at {}", state, pos, e)
                    }
                }
            }
            val pastedEntities = mutableSetOf<UUID>()
            for ((shipId, entityInfos) in entitiesToProcess) {
                if (shipId !in remaining) continue
                for (entityInfo in entityInfos) {
                    val typeId = entityInfo.nbt.getString("id")
                    val box = AABB(entityInfo.pos, entityInfo.pos).inflate(0.5)
                    level.getEntitiesOfClass(Entity::class.java, box).forEach { entity ->
                        if (entity !is ICopyableEntity) return@forEach
                        if (EntityType.getKey(entity.type).toString() != typeId) return@forEach
                        if (!pastedEntities.add(entity.uuid)) return@forEach

                        entity.onPaste(level, entityInfo.nbt, oldIdToNewId, centerMigrate, oldJointIdsToNewIds)
                    }
                }
            }
            for ((shipId, attachmentBytes) in shipsNeedingAttachmentLoad) {
                if (shipId !in remaining) continue
                val ship = level.shipObjectWorld.loadedShips.getById(shipId) ?: continue

                val attachmentData = NbtIo.read(DataInputStream(ByteArrayInputStream(attachmentBytes)))
                for (className in attachmentData.allKeys) {
                    val clazz = try {
                        Class.forName(className)
                    } catch (e: ClassNotFoundException) {
                        print(e)
                        continue
                    }
                    if (!ICopyableAttachment::class.java.isAssignableFrom(clazz)) continue

                    val attachmentTag = attachmentData.getCompound(className)
                    val attachment = (ship.getAttachment(clazz) ?: clazz.getDeclaredConstructor().newInstance()) as ICopyableAttachment
                    attachment.onPaste(level, ship, oldIdToNewShip, centerMigrate, oldJointIdsToNewIds, attachmentTag)
                    ship.setAttachment(attachment)
                }
            }

            extensions.forEach { (modId, extension) ->
                val context = VdexPasteContext(
                    schem,
                    schem.nbtData[VdexExtensions.payloadFile(modId)]?.copy(),
                    oldIdToNewShip,
                    origins,
                    oldJointIdsToNewIds
                )
                try {
                    extension.onPasted(level, context)
                } catch (e: Exception) {
                    logger.error("VDex extension {} failed to paste {}", modId, filename, e)
                }
            }
        }

        return null
    }

    private fun templateOrigin(level: ServerLevel, ship: ServerShip, template: StructureTemplate): BlockPos {
        val toCenter = ship.chunkClaim.getCenterBlockCoordinates(level.yRange, Vector3i())
        return BlockPos(
            toCenter.x - template.size.x / 2,
            toCenter.y - template.size.y / 2,
            toCenter.z - template.size.z / 2
        )
    }

    internal class PendingPaste(
        private val adapter: GameToPhysicsAdapter,
        shipIds: Set<Long>,
        joints: Map<Int, VSJoint>
    ) {
        var ships = shipIds
            private set
        private var retained = joints
        private var pending = adapter.addJointsWhenReady(joints)

        fun retainShips(present: (Long) -> Boolean) {
            if (ships.all(present)) return
            ships = ships.filterTo(mutableSetOf(), present)
            retained = retained.filterValues { it.shipId0 in ships && it.shipId1 in ships }
            if (pending.cancel(false)) pending = adapter.addJointsWhenReady(retained)
        }

        fun ready(loaded: (Long) -> Boolean) = pending.isDone && ships.all(loaded)

        fun finish(): Map<Int, Int> {
            if (!pending.isDone && pending.cancel(false)) return emptyMap()
            return pending.join().filterKeys { it in retained }
        }

        fun cancel() {
            pending.cancel(false)
        }
    }

    private fun finishPasteWhenReady(
        level: ServerLevel,
        shipIds: Set<Long>,
        joints: Map<Int, VSJoint>,
        finish: (Set<Long>, Map<Int, Int>) -> Unit
    ) {
        val world = level.shipObjectWorld
        val startTick = level.server.tickCount
        val dimension = level.dimensionId
        val paste = PendingPaste(ValkyrienSkiesMod.getOrCreateGTPA(dimension), shipIds, joints)
        lateinit var onStop: RegisteredListener
        val onTick = ValkyrienSkiesMod.api.tickEndEvent.on { event, listener ->
            if (event.world !== world) return@on
            paste.retainShips { world.allShips.getById(it)?.chunkClaimDimension == dimension }
            val ready = paste.ready { world.loadedShips.getById(it) != null }
            if (!ready && level.server.tickCount - startTick < PASTE_TIMEOUT_TICKS) return@on
            listener.unregister()
            onStop.unregister()
            if (!ready) {
                logger.warn("Timed out waiting for {} pasted ships and {} joints, restoring available data", shipIds.size, joints.size)
            }
            val ids = paste.finish()
            if (ids.size != joints.size) {
                logger.warn("Failed to restore schematic joints {}", joints.keys - ids.keys)
            }
            finish(paste.ships, ids)
        }
        onStop = VSGameEvents.serverStopped.on { _, listener ->
            onTick.unregister()
            listener.unregister()
            paste.cancel()
        }
    }

    fun saveShip(level: ServerLevel, mainShip: ServerShip, filename: String, creator: String = "Unknown", description: String = "No description provided."): VdexMetadata {

        //todo: add stylistic name param to command probably
        val name = filename

        val extensions = VdexExtensions.all()

        // Find all connected ships via constraints
        val gtpa = ValkyrienSkiesMod.getOrCreateGTPA(level.dimensionId)
        val collectedModList = mutableListOf<String>()
        val shipBlocks = collectConnectedShips(level, gtpa, mainShip, extensions.values)
            .associateWith { collectShipBlocks(level, it, collectedModList) }
            .filterValues { it.isNotEmpty() }
        val savedShips = shipBlocks.keys.toList()
        val excludedJoints = extensions.values.flatMapTo(HashSet()) { it.excludedJoints(level) }

        val mainTransform = (savedShips.firstOrNull() ?: mainShip).transform
        val mainPos = mainTransform.position
        val mainRot = mainTransform.rotation
        val invMainRot = Quaterniond(mainRot).invert()

        val shipEntries = mutableListOf<VdexShipEntry>()
        val origins = mutableMapOf<Long, BlockPos>()
        val nbtData = mutableMapOf<String, CompoundTag>()
        val centerPositions = savedShips.centerPositions(level)

        for ((ship, blocks) in shipBlocks) {
            val nbtFileName = "ship_${shipEntries.size}.nbt"

            val minMax = ShipAssembler.findMinAndMax(blocks)
            val minB = minMax.first
            val maxB = minMax.second
            val template = StructureTemplate()
            (template as StructureTemplateFillFromVoxelSet).`vs$fillFromVoxelSet`(
                level, blocks, ship, savedShips,
                centerPositions,
                minB, maxB
            )

            val tag = template.save(CompoundTag())
            val templateContext = VdexTemplateContext(ship, nbtFileName, minB, tag, savedShips)
            extensions.values.forEach { it.editTemplate(level, templateContext) }
            nbtData[nbtFileName] = tag

            val relPos = Vector3d(ship.transform.position)
                .sub(mainPos)
                .rotate(invMainRot)

            val relRot = Quaterniond(invMainRot)
                .mul(Quaterniond(ship.transform.rotation))

            val attachmentData = CompoundTag()
            if (ship is LoadedServerShip) {
                for (attachment in ship.getAllAttachments()) {
                    if (attachment is ICopyableAttachment) {
                        val attachmentTag = attachment.onCopy(level, ship, savedShips, centerPositions)
                        attachmentData.put(attachment.javaClass.name, attachmentTag)
                    }
                }
            }

            val baos = ByteArrayOutputStream()
            NbtIo.write(attachmentData, DataOutputStream(baos))

            val attachmentsAsBytes = baos.toByteArray()

            shipEntries.add(VdexShipEntry(
                name = ship.slug ?: "ship_${shipEntries.size}",
                nbtFile = nbtFileName,
                relativePos = relPos,
                relativeRot = relRot,
                isStatic = ship.isStatic,
                scale = ship.transform.scaling.x(),
                previousId = ship.id,
                previousCenter = ship.shipAABB?.center(Vector3d()) ?: Vector3d(),
                attachedData = attachmentsAsBytes,
                templatePivot = Vector3d(ship.transform.positionInModel).sub(minB.x.toDouble(), minB.y.toDouble(), minB.z.toDouble()),
            ))
            origins[ship.id] = minB
        }

        // Build ship ID -> index map for constraint references
        val shipIdToIndex = mutableMapOf<Long, Int>()
        for (idx in savedShips.indices) {
            shipIdToIndex[savedShips[idx].id] = idx
        }

        // Collect constraints between ships in the set
        val constraintEntries = mutableListOf<VdexConstraintEntry>()
        val seenJoints = mutableSetOf<Any>()
        for (ship in savedShips) {
            val jointIds = gtpa.getJointsFromShip(ship.id) ?: continue
            for (jointId in jointIds) {
                if (!seenJoints.add(jointId)) continue
                val joint = gtpa.getJointById(jointId) ?: continue
                if (!joint.shouldBeSerialized) continue
                if (jointId in excludedJoints) continue

                val idx0 = shipIdToIndex[joint.shipId0] ?: continue
                val idx1 = shipIdToIndex[joint.shipId1] ?: continue

                // We can't rely on our ship iterator here because it could be either ship0 OR ship1
                val firstShip = savedShips[idx0]
                val secondShip = savedShips[idx1]

                constraintEntries.add(VdexConstraintEntry(
                    joint,
                    VdexConstraintMetadata(
                        idx0,
                        idx1,
                        joint.pose0.pos.sub(firstShip.shipAABB!!.center(Vector3d()), Vector3d()),
                        joint.pose1.pos.sub(secondShip.shipAABB!!.center(Vector3d()), Vector3d()),
                    ),
                    jointId
                ))
            }
        }

        val socialMetadata = VdexSocialMetadata(
            name = name,
            author = creator,
            description = description
        )

        val metadata = VdexMetadata(
            version = 1,
            social = socialMetadata,
            ships = shipEntries,
            constraints = constraintEntries,
            shipIdToIndex = shipIdToIndex
        )

        val saveContext = VdexSaveContext(savedShips, metadata, origins)
        extensions.forEach { (modId, extension) ->
            val payload = extension.save(level, saveContext) ?: return@forEach
            nbtData[VdexExtensions.payloadFile(modId)] = payload
            if (modId != "valkyrienskies") collectedModList.add(modId)
        }

        val modList = mutableListOf(
            VdexModEntry("valkyrienskies", ValkyrienSkiesMod.platformUtils.getModVersion("valkyrienskies"), true),
        )
        modList.addAll(
            collectedModList
                .distinct()
                .sorted()
                .map { VdexModEntry(it, ValkyrienSkiesMod.platformUtils.getModVersion(it), true) }
        )

        // Save to world/schematics/ directory
        val schematicsDir = getSchematicDirectory(level.server)

        val filePath = schematicsDir.resolve("$filename.vdex")

        VdexIO.write(filePath, metadata, modList, nbtData)


        return metadata.copy()
    }

    private fun collectConnectedShips(
        level: ServerLevel,
        gtpa: GameToPhysicsAdapter,
        mainShip: ServerShip,
        extensions: Collection<VdexExtension>,
    ): List<ServerShip> {
        val root = level.shipObjectWorld.loadedShips.getById(mainShip.id) ?: mainShip
        val found = linkedMapOf(mainShip.id to root)
        val coveredByJoints = mutableSetOf<Long>()
        val queue = ArrayDeque(listOf(mainShip.id))

        fun include(id: Long) {
            if (id in found) return
            val ship = level.shipObjectWorld.loadedShips.getById(id) ?: return
            if (ship.chunkClaimDimension != level.dimensionId) return
            found[id] = ship
            queue.add(id)
        }

        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id !in coveredByJoints) {
                val connected = gtpa.getAllConnectedShips(id)
                coveredByJoints.addAll(connected)
                connected.forEach(::include)
            }
            extensions.forEach { extension -> extension.collectConnectedShips(level, id).forEach(::include) }
        }
        return found.values.toList()
    }

    fun collectShipBlocks(level: ServerLevel, ship: ServerShip, collectedModList: MutableList<String> = mutableListOf()): List<BlockPos> {
        val blocks = mutableListOf<BlockPos>()
        //if (ship !is LoadedServerShip) return blocks

        ship.activeChunksSet.forEach { cx, cz ->
            val chunk = level.getChunk(cx, cz)
            val sections = chunk.sections
            for (sIdx in sections.indices) {
                val section = sections[sIdx] ?: continue
                if (section.hasOnlyAir()) continue
                val baseY = chunk.getSectionYFromSectionIndex(sIdx) shl 4
                for (lx in 0..15) {
                    for (ly in 0..15) {
                        for (lz in 0..15) {
                            val state = section.getBlockState(lx, ly, lz)
                            if (!state.isAir) {
                                val namespace = BuiltInRegistries.BLOCK.getKey(state.block).namespace
                                if (!collectedModList.contains(namespace) && namespace != "valkyrienskies") {
                                    collectedModList.add(namespace)
                                }
                                blocks.add(BlockPos(
                                    (cx shl 4) + lx,
                                    baseY + ly,
                                    (cz shl 4) + lz
                                ))
                            }
                        }
                    }
                }
            }
        }
        return blocks
    }

    class DelayedICopyableProcessor(
        val blocks: MutableList<StructureTemplate.StructureBlockInfo>,
        val entities: MutableList<StructureTemplate.StructureEntityInfo>
    ): StructureProcessor(), EntityStructureProcessor {
        override fun processBlock(
            levelReader: LevelReader, oldBPos: BlockPos, newBPos: BlockPos,
            oldStructureBlockInfo: StructureTemplate.StructureBlockInfo,
            newStructureBlockInfo: StructureTemplate.StructureBlockInfo, structurePlaceSettings: StructurePlaceSettings
        ): StructureTemplate.StructureBlockInfo {
            newStructureBlockInfo.nbt?.let { MovedBlockEntityTags.relocate(newStructureBlockInfo.state, it) }
            if (newStructureBlockInfo.state.block is ICopyableBlock) {
                blocks.add(StructureTemplate.StructureBlockInfo(
                    newStructureBlockInfo.pos.immutable(), newStructureBlockInfo.state, newStructureBlockInfo.nbt?.copy()
                ))
                return StructureTemplate.StructureBlockInfo(newStructureBlockInfo.pos, newStructureBlockInfo.state, null)
            }
            return newStructureBlockInfo
        }

        override fun processEntity(
            levelReader: LevelReader, seedPos: BlockPos,
            oldStructureEntityInfo: StructureTemplate.StructureEntityInfo,
            newStructureEntityInfo: StructureTemplate.StructureEntityInfo,
            structurePlaceSettings: StructurePlaceSettings, template: StructureTemplate
        ): StructureTemplate.StructureEntityInfo {
            entities.add(StructureTemplate.StructureEntityInfo(
                newStructureEntityInfo.pos, newStructureEntityInfo.blockPos.immutable(), newStructureEntityInfo.nbt.copy()
            ))
            return newStructureEntityInfo
        }

        // getType is used for referencing this processor from a datapack, which we don't need
        override fun getType(): StructureProcessorType<*>? = null
    }
}

/**
 * Set [useAABB] to false if you have yet to paste blocks to the ship
 */
private fun List<ServerShip>.centerPositions(level: ServerLevel, useAABB: Boolean = true): Map<Long, Vector3d> {
    return if (useAABB) {
        this.associate { ship ->
            ship.id to (ship.shipAABB?.center(Vector3d()) ?: Vector3d())
        }
    } else {
        this.associate { ship ->
            ship.id to Vector3d(ship.chunkClaim.getCenterBlockCoordinates(level.yRange).toBlockPos().center.toJOML())
        }
    }
}
