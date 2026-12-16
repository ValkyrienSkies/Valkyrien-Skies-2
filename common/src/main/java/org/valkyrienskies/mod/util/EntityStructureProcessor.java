package org.valkyrienskies.mod.util;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

public interface EntityStructureProcessor {
    default StructureTemplate.StructureEntityInfo processEntity(
        LevelReader levelReader,
        BlockPos seedPos,
        StructureTemplate.StructureEntityInfo oldStructureEntityInfo,
        StructureTemplate.StructureEntityInfo newStructureEntityInfo,
        StructurePlaceSettings structurePlaceSettings,
        StructureTemplate template
    ) {
        return newStructureEntityInfo;
    }
}
