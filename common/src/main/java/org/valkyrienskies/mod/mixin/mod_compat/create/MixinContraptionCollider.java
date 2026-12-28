package org.valkyrienskies.mod.mixin.mod_compat.create;

import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toJOML;
import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toMinecraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.ContraptionCollider;
import com.simibubi.create.content.contraptions.TranslatingContraption;
import com.simibubi.create.foundation.collision.Matrix3d;
import javax.annotation.Nullable;
import net.createmod.catnip.math.VecHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.compat.create.ContraptionColliderTransform;

@Mixin(ContraptionCollider.class)
public abstract class MixinContraptionCollider {
    @Shadow
    static Vec3 collide(Vec3 p_20273_, Entity e) {
        return p_20273_;
    }

    @Unique
    private static final Logger LOGGER = LogManager.getLogger("Clockwork.MixinContraptionCollider");

    @Unique
    private static AABB entityGetBoundingBox(AbstractContraptionEntity abstractContraptionEntity, Entity instance) {
        AABB tempAabb = instance.getBoundingBox();
        if (!VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), instance.blockPosition()) && VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), BlockPos.containing(abstractContraptionEntity.getAnchorVec()))) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(instance.getCommandSenderWorld(), abstractContraptionEntity.getAnchorVec());
            if (ship != null) {
                AABBd temp = new AABBd();
                temp.set(toJOML(tempAabb)).transform(ship.getWorldToShip());
                tempAabb = toMinecraft(temp);
            }
        }
        return tempAabb;
    }

    @Unique
    private static Vec3 entityPosition(AbstractContraptionEntity abstractContraptionEntity, Entity instance, boolean old) {
        Vec3 tempVec = old ? new Vec3(instance.xo, instance.yo, instance.zo) : instance.position();
        if (!VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), instance.blockPosition()) && VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), BlockPos.containing(abstractContraptionEntity.getAnchorVec()))) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(abstractContraptionEntity.getCommandSenderWorld(), abstractContraptionEntity.getContraption().anchor);
            if (ship != null) {
                Vector3d translatedPos = ship.getTransform().getWorldToShip().transformPosition(toJOML(tempVec));
                tempVec = toMinecraft(translatedPos);
            }
        }
        return tempVec;
    }

    @Unique
    private static Vec3 getSetEntityDeltaMovement(AbstractContraptionEntity abstractContraptionEntity, Entity instance, @Nullable Vec3 motion,
        boolean resolveContact) {
        Vec3 tempVec = instance.getDeltaMovement();
        if (!VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), instance.blockPosition()) && VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), new BlockPos(abstractContraptionEntity.getContraption().anchor))) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(instance.getCommandSenderWorld(), abstractContraptionEntity.getContraption().anchor);
            if (ship != null) {
                if (motion != null) {
                    if (!VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), BlockPos.containing(abstractContraptionEntity.getAnchorVec()))) {
                        motion = toMinecraft(ship.getWorldToShip().transformDirection(toJOML(motion)));
                    } else {
                        motion = toMinecraft(ship.getShipToWorld().transformDirection(toJOML(motion)));
                        if (resolveContact && instance instanceof Player) {
                            motion = tempVec.add(ContraptionColliderTransform.playerResponse(motion.subtract(tempVec)));
                        }
                    }
                    ((IEntityDraggingInformationProvider)instance).getDraggingInformation().setLastShipStoodOn(ship.getId());
                    instance.setDeltaMovement(motion);
                    motion = null;
                }
                tempVec = toMinecraft(ship.getWorldToShip().transformDirection(toJOML(tempVec)));
            }
        }
        if (motion != null) {
            instance.setDeltaMovement(motion);
        }
        return tempVec;
    }

    private static void warn1(Vector3d vec3) {
        LOGGER.warn("Warning setPosDistance too high ignoring setPos request [" + vec3.x + "," + vec3.y + "," + vec3.z + "]");
    }

    private static void warn2(double x, double y, double z) {
        LOGGER.warn("Warning DEFAULT setPosDistance too high ignoring setPos request [" + x + "," + y + "," + z + "]");
    }

    private static void setOfPos(AbstractContraptionEntity abstractContraptionEntity, Entity instance, double x, double y, double z) {
        if (VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), BlockPos.containing(x, y, z)) &&
                !VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), instance.blockPosition())) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(instance.getCommandSenderWorld(), abstractContraptionEntity.getContraption().anchor);
            if (ship != null) {
                Vector3d newPos = new Vector3d(x, y, z);
                ship.getShipToWorld().transformPosition(newPos, newPos);
                if (instance.position().distanceTo(toMinecraft(newPos)) < ContraptionColliderTransform.MAX_MOVEMENT) {
                    instance.setPos(newPos.x, newPos.y, newPos.z);
                } else
                    warn1(newPos);
            }
        } else {

            if (instance.position().distanceTo(new Vec3(x, y, z)) < ContraptionColliderTransform.MAX_MOVEMENT) {
                instance.setPos(x, y, z);
            } else
                warn2(x, y, z);
        }
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setPos(DDD)V"))
    private static void redirectSetPos(Entity instance, double x, double y, double z,
        final AbstractContraptionEntity contraption) {
        setOfPos(contraption, instance, x, y, z);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"))
    private static AABB redirectContraptionGetBoundingBox(AbstractContraptionEntity instance) {
        return VSGameUtilsKt.transformAabbToWorld(instance.getCommandSenderWorld(), instance.getBoundingBox());
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"))
    private static AABB redirectEntityGetBoundingBox(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityGetBoundingBox(contraption, instance);
    }

    /*
    @Redirect(method="collideEntities",at = @At(value="INVOKE_ASSIGN",target = "Lnet/minecraft/world/phys/AABB;getCenter()Lnet/minecraft/world/phys/Vec3;",ordinal = 3))
    private static Vec3 redirectGetCenter(AABB instance){
        if(instance)
        return instance.getCenter();
    }*/

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectEntityPosition(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, false);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectEntityGetDeltaMovement(Entity instance,
        final AbstractContraptionEntity contraption) {
        return getSetEntityDeltaMovement(contraption, instance, null, false);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private static void redirectEntitySetDeltaMovement(Entity instance, Vec3 motion,
        final AbstractContraptionEntity contraption) {
        getSetEntityDeltaMovement(contraption, instance, motion, true);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getX()D"))
    private static double redirectEntityGetX(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, false).x;
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getY()D"))
    private static double redirectEntityGetY(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, false).y;
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getZ()D"))
    private static double redirectEntityGetZ(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, false).z;
    }


    @Redirect(method = "collideEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;xo:D", opcode = Opcodes.GETFIELD))
    private static double redirectEntityGetXo(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, true).x;
    }

    @Redirect(method = "collideEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;zo:D", opcode = Opcodes.GETFIELD))
    private static double redirectEntityGetZo(Entity instance,
        final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, true).z;
    }

    private static Vec3 worldToContraptionTranslation(AbstractContraptionEntity abstractContraptionEntity, Entity entity, Vec3 anchorVec, Matrix3d rotationMatrix, float yawOffset) {

        if (VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), abstractContraptionEntity.getContraption().anchor)
                && !VSGameUtilsKt.isBlockInShipyard(abstractContraptionEntity.getCommandSenderWorld(), entity.blockPosition())) {

            Ship ship = VSGameUtilsKt.getShipManagingPos(abstractContraptionEntity.getCommandSenderWorld(), abstractContraptionEntity.getContraption().anchor);
            if (ship != null) {
                Vec3 entityPosition = entityPosition(abstractContraptionEntity, entity, false);
                Vec3 centerY = new Vec3(0, entityGetBoundingBox(abstractContraptionEntity, entity)
                        .getYsize() / 2, 0);
                Vec3 position = entityPosition;
                position = position.add(centerY);
                position = position.subtract(VecHelper.CENTER_OF_ORIGIN);
                position = position.subtract(anchorVec);
                position = VecHelper.rotate(position, -yawOffset, Direction.Axis.Y);
                position = rotationMatrix.transform(position);
                position = position.add(VecHelper.CENTER_OF_ORIGIN);
                position = position.subtract(centerY);
                position = position.subtract(entityPosition);

                return position;
            }
        }
        return ContraptionCollider.getWorldToLocalTranslation(entity, anchorVec, rotationMatrix, yawOffset);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;getPrevPositionVec()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectGetPrevPositionVec(AbstractContraptionEntity instance) {

        Vec3 prevPos = instance.getPrevPositionVec();

        if (VSGameUtilsKt.isBlockInShipyard(instance.level(), BlockPos.containing(instance.getAnchorVec())) && !VSGameUtilsKt.isBlockInShipyard(instance.level(), BlockPos.containing(instance.getPrevAnchorVec()))) {
            Ship ship = VSGameUtilsKt.getShipManagingPos(instance.level(), instance.getAnchorVec());
            if (ship != null) {
                Vec3 result = toMinecraft(ship.getWorldToShip().transformPosition(toJOML(instance.getPrevPositionVec())));
                instance.xo = result.x;
                instance.yo = result.y;
                instance.zo = result.z;
                prevPos = result;
            }
        }


        if (!VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), BlockPos.containing(prevPos)) && VSGameUtilsKt.isBlockInShipyard(instance.getCommandSenderWorld(), BlockPos.containing(instance.position()))) {
            //instance.setOldPosAndRot();
            //prevPos = instance.position();
            /*
            Ship ship = VSGameUtilsKt.getShipManagingPos(instance.getCommandSenderWorld(), instance.position());
            if (ship != null) {
                Vec3 transformedPrevPos = toMinecraft(ship.getWorldToShip().transformPosition(toJOML(prevPos)));
                prevPos = transformedPrevPos;
            }*/
        }
        return prevPos;
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/ContraptionCollider;getWorldToLocalTranslation(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lcom/simibubi/create/foundation/collision/Matrix3d;F)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectGetWorldToLocalTranslation(Entity entity, Vec3 anchorVec, Matrix3d rotationMatrix, float yawOffset,
        final AbstractContraptionEntity contraption) {
        return worldToContraptionTranslation(contraption, entity, anchorVec, rotationMatrix, yawOffset);
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/ContraptionCollider;collide(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/phys/Vec3;", ordinal = 0))
    private static Vec3 resolvePlayerContact(final Vec3 motion, final Entity entity,
        final AbstractContraptionEntity contraption) {
        final Ship contraptionShip = VSGameUtilsKt.getShipManagingPos(contraption.level(), contraption.getAnchorVec());
        final Ship entityShip = VSGameUtilsKt.getShipManagingPos(entity.level(), entity.blockPosition());
        final boolean playerOnShip = entity instanceof Player && contraptionShip != null && entityShip == null;
        return ContraptionColliderTransform.collide(motion, contraptionShip, entityShip,
            delta -> collide(playerOnShip ? ContraptionColliderTransform.playerResponse(delta) : delta, entity));
    }

    @ModifyExpressionValue(method = "savePlayerFromClipping", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;toGlobalVector(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;"),
        require = 0)
    private static Vec3 vs$worldContactPoint(final Vec3 hit,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption) {
        final Vec3 anchor = contraption.getAnchorVec();
        final Ship ship = VSGameUtilsKt.getLoadedShipManagingPos(contraption.level(), anchor.x, anchor.y, anchor.z);
        return ship instanceof ClientShip client
            ? toMinecraft(client.getRenderTransform().getShipToWorld().transformPosition(toJOML(hit))) : hit;
    }

    @ModifyArg(method = "collideEntities", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/sync/ClientMotionPacket;<init>(Lnet/minecraft/world/phys/Vec3;ZF)V",
        ordinal = 1), index = 0)
    private static Vec3 sendWorldMotion(final Vec3 motion,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption, @Local(ordinal = 0) final Entity player) {
        return VSGameUtilsKt.isBlockInShipyard(contraption.level(), BlockPos.containing(contraption.getAnchorVec()))
            ? player.getDeltaMovement() : motion;
    }

    @Redirect(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/ContraptionCollider;collide(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/phys/Vec3;", ordinal = 1))
    private static Vec3 redirectEntityGetBoundingBoxCollide(final Vec3 motion, final Entity entity,
        final AbstractContraptionEntity contraption) {
        final Ship contraptionShip = VSGameUtilsKt.getShipManagingPos(contraption.level(), contraption.getAnchorVec());
        final Ship entityShip = VSGameUtilsKt.getShipManagingPos(entity.level(), entity.blockPosition());
        final Vec3 travel = entity instanceof Player && contraptionShip != null && entityShip == null &&
            contraption.getContraption() instanceof TranslatingContraption
            ? ContraptionColliderTransform.playerPlatformMotion(motion, contraptionShip) : motion;
        return ContraptionColliderTransform.collide(travel, contraptionShip, entityShip, delta -> collide(delta, entity));
    }

    @Inject(method = "worldToLocalPos(Lnet/minecraft/world/phys/Vec3;Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private static void modPosition(Vec3 entity, AbstractContraptionEntity contraptionEntity, CallbackInfoReturnable<Vec3> cir) {
        if (VSGameUtilsKt.isBlockInShipyard(contraptionEntity.getCommandSenderWorld(), new BlockPos(contraptionEntity.getContraption().anchor))
                && !VSGameUtilsKt.isBlockInShipyard(contraptionEntity.getCommandSenderWorld(), BlockPos.containing(entity))) {

            Ship ship = VSGameUtilsKt.getShipManagingPos(contraptionEntity.getCommandSenderWorld(), contraptionEntity.getContraption().anchor);
            if (ship != null) {
                cir.setReturnValue(ContraptionCollider.worldToLocalPos(entity, toMinecraft(ship.getShipToWorld().transformPosition(toJOML(contraptionEntity.getAnchorVec()))), contraptionEntity.getRotationState()));
            }
        }
    }

    @Redirect(method = "handleDamageFromTrain", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectEntityGetDeltaMovementFromTrain(Entity instance,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption) {
        return getSetEntityDeltaMovement(contraption, instance, null, false);
    }

    @Redirect(method = "bounceEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectEntityPositionBounceEntity(Entity instance,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption) {
        return entityPosition(contraption, instance, false);
    }

    @Redirect(method = "bounceEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 redirectEntityGetDeltaMovementBounceEntity(Entity instance,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption) {
        return getSetEntityDeltaMovement(contraption, instance, null, false);
    }

    @Redirect(method = "bounceEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private static void redirectEntitySetDeltaMovementBounceEntity(Entity instance, Vec3 motion,
        @Local(argsOnly = true) final AbstractContraptionEntity contraption) {
        getSetEntityDeltaMovement(contraption, instance, motion, false);
    }
}
