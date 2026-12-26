// How a level of light is a light coordinate in the installed Sodium's vertices, level / 16 + VS_LIGHT_COORD_OFFSET. Sodium 0.5 and
// Embeddium take it as vanilla packs it, 0.9 adds half a level. What the VS shaders work out for themselves has to be the same,
// or a ship's lamp, or a ship in the world's light, is half a level off from the same blocks in the world.
#ifdef VS_SODIUM_09
const float VS_LIGHT_COORD_OFFSET = 0.5 / 16.0;
#else
const float VS_LIGHT_COORD_OFFSET = 0.0;
#endif
