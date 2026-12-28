package org.valkyrienskies.mod.compat.create;

import com.simibubi.create.content.fluids.hosePulley.HosePulleyBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.INamedIconOptions;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollOptionBehaviour;
import com.simibubi.create.foundation.gui.AllIcons;
import net.createmod.catnip.lang.Lang;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

public enum HosePulleyMode implements INamedIconOptions {
    AUTOMATIC(AllIcons.I_CENTERED),
    SHIP(AllIcons.I_MOVE_PLACE),
    WORLD(AllIcons.I_MOVE_PLACE_RETURNED);

    public interface Provider {
        HosePulleyMode vs$getHoseMode();
    }

    private final AllIcons icon;
    private final String translationKey;

    HosePulleyMode(final AllIcons icon) {
        this.icon = icon;
        translationKey = "misc.valkyrienskies.create.hose_pulley_mode." + Lang.asId(name());
    }

    @Override
    public AllIcons getIcon() {
        return icon;
    }

    @Override
    public String getTranslationKey() {
        return translationKey;
    }

    public static ScrollOptionBehaviour<HosePulleyMode> create(final HosePulleyBlockEntity pulley) {
        return new ScrollOptionBehaviour<>(HosePulleyMode.class,
            Component.translatable("misc.valkyrienskies.create.hose_pulley_mode"), pulley, new ValueBoxTransform.Sided() {
                @Override
                protected Vec3 getSouthLocation() {
                    return new Vec3(0.5, 0.5, 15.5 / 16);
                }

                @Override
                protected boolean isSideActive(final BlockState state, final Direction side) {
                    return side.getAxis() == state.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis();
                }
            });
    }

    public BlockPos resolve(final Level level, final BlockPos origin, final BlockPos target) {
        return switch (this) {
            case AUTOMATIC -> HoseTarget.fillRoot(level, origin, target, null);
            case SHIP -> target;
            case WORLD -> BlockPos.containing(VSGameUtilsKt.toWorldCoordinates(level, Vec3.atCenterOf(target)));
        };
    }
}
