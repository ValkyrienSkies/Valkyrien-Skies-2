package org.valkyrienskies.mod.common.render.batched;

import java.util.List;
import java.util.Set;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

final class AnimatedSpriteIndex {

    private static final int GRID_SIZE = 32;
    private static final TextureAtlasSprite[] EMPTY_CELL = new TextureAtlasSprite[0];

    private final TextureAtlasSprite[][] cells = new TextureAtlasSprite[GRID_SIZE * GRID_SIZE][];
    private TextureAtlas cachedAtlas;

    void rebuildIfNeeded(final TextureAtlas atlas, final List<TextureAtlasSprite> animatedSprites) {
        if (atlas == cachedAtlas) {
            return;
        }
        cachedAtlas = atlas;
        for (int i = 0; i < cells.length; i++) {
            cells[i] = null;
        }
        for (int i = 0; i < animatedSprites.size(); i++) {
            final TextureAtlasSprite sprite = animatedSprites.get(i);
            final int uMin = Math.max(0, Math.min(GRID_SIZE - 1, (int) Math.floor(sprite.getU0() * GRID_SIZE)));
            final int uMax = Math.max(0, Math.min(GRID_SIZE - 1, (int) Math.floor(sprite.getU1() * GRID_SIZE)));
            final int vMin = Math.max(0, Math.min(GRID_SIZE - 1, (int) Math.floor(sprite.getV0() * GRID_SIZE)));
            final int vMax = Math.max(0, Math.min(GRID_SIZE - 1, (int) Math.floor(sprite.getV1() * GRID_SIZE)));
            for (int v = vMin; v <= vMax; v++) {
                final int row = v * GRID_SIZE;
                for (int u = uMin; u <= uMax; u++) {
                    final int idx = row + u;
                    final TextureAtlasSprite[] prev = cells[idx];
                    if (prev == null) {
                        cells[idx] = new TextureAtlasSprite[] { sprite };
                    } else {
                        final TextureAtlasSprite[] next = new TextureAtlasSprite[prev.length + 1];
                        System.arraycopy(prev, 0, next, 0, prev.length);
                        next[prev.length] = sprite;
                        cells[idx] = next;
                    }
                }
            }
        }
    }

    void collectIfAnimated(final float u, final float v, final Set<TextureAtlasSprite> out) {
        if (cachedAtlas == null) {
            return;
        }
        final int gx = Math.max(0, Math.min(GRID_SIZE - 1, (int) (u * GRID_SIZE)));
        final int gy = Math.max(0, Math.min(GRID_SIZE - 1, (int) (v * GRID_SIZE)));
        final TextureAtlasSprite[] candidates = cells[gy * GRID_SIZE + gx];
        if (candidates == null || candidates == EMPTY_CELL) {
            return;
        }
        for (int i = 0; i < candidates.length; i++) {
            final TextureAtlasSprite sprite = candidates[i];
            if (u >= sprite.getU0() && u <= sprite.getU1() && v >= sprite.getV0() && v <= sprite.getV1()) {
                out.add(sprite);
            }
        }
    }
}
