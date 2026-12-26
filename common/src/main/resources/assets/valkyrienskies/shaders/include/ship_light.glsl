// ===== The light on a face, with ships about ========================================================================
// What the VS chunk shaders and shader packs' terrain programs (IrisTerrainLightingShader) light a point with. There is no other
// code for it: what only one of them has to do is get its light coordinate into levels of light, 0..15, and back.
//
// Import with VS_LIGHT_TERRAIN for terrain, VS_LIGHT_SHIP for ships, or both, in the fragment stage (with VS_SHADE_NO_VARYINGS
// also in the vertex stage), where vs_ship_shade.glsl's vertex half has run. The features are
//   VS_FLOOD_GRID     there are compute shaders, and with them ships' boxes and the flood; else ships' lamps by distance alone
//   VS_DYNAMIC_LIGHT  ships take the world's light where they are
//   VS_SHIP_ON_SHIP   ships take other ships' shadow and light
// rel is the point from renderOrigin, the block of the camera: small numbers however far out it is.
#ifndef VS_FLOOD_GRID
#import <valkyrienskies:include/emitter_light.glsl>
#endif
#ifdef VS_DYNAMIC_LIGHT
#import <valkyrienskies:include/world_light.glsl>
#endif

// What ships' own boxes say of a point: the sky light they take away (.x), of `sky` that would be there without them, and the light their lamps give (.y).
// The first step of both functions below, which take what it returns: a program that lights terrain and ships goes through it once.
vec2 vs_lightOfShips(float sky, vec3 rel, ivec3 renderOrigin, vec3 normal) {
#ifdef VS_FLOOD_GRID
    return u_VsFloodGridValid != 0 ? vsf_shipsLight(rel, renderOrigin, normal, sky) : vec2(0.0);
#else
    return vec2(0.0, vs_shipEmitterLight(rel + vec3(renderOrigin)));
#endif
}

#ifdef VS_LIGHT_TERRAIN
// The light on the world's own blocks. world: what vanilla has there. ships: vs_lightOfShips of its sky light. fromShips: what of the block light is ships' lamps'.
vec2 vs_terrainLight(vec2 world, vec2 ships, vec3 rel, ivec3 renderOrigin, vec3 normal, out float fromShips) {
    fromShips = ships.y;
#ifdef VS_FLOOD_GRID
    // World and sky light that a ship's hull keeps from here: vanilla's light engine cannot see ships. Taken off vanilla's own
    // smooth light, so nothing changes wherever no ship blocks anything. From the ships' own boxes, and from the flood where a
    // vertex found something else in the way.
    if (u_VsFloodGridValid != 0) {
        vec3 worldPos = rel + vec3(renderOrigin);
        vec2 deficit = vec2(0.0, ships.x);
        if (vsf_asksFlood()) {
            // From the cells in front of the face only, smoothed as vanilla smooths light.
            vec2 flooded = vsf_deficitVanilla(worldPos, normal);
            deficit = vec2(flooded.x * v_VsShadeFlood.z, mix(deficit.y, flooded.y, v_VsShadeFlood.x));
        }
        if (v_VsShadeFlood.y > 0.0) fromShips = mix(fromShips, max(vsf_floodTrilinear(worldPos), 0.0), v_VsShadeFlood.y);
        world = max(world - deficit, vec2(0.0));
    }
#endif
    // Ship light goes in as whichever is brighter, like any other block light.
    return vec2(max(world.x, fromShips), world.y);
}
#endif

#ifdef VS_LIGHT_SHIP
// The light on a ship's block. baked: from the shipyard, where the block light is that of the ship's own lamps, and the sky open.
// ships: vs_lightOfShips of an open sky, 15; what of it is really there is found out here.
// ao: the AO of the world's blocks on it, less than 0 where there is nothing to say about that. fromWorld, fromShips: what of the
// block light is the world's, and other ships' lamps'.
vec2 vs_shipLight(vec2 baked, vec2 ships, vec3 rel, ivec3 renderOrigin, vec3 normal, bool takesWorldLight,
                  out float ao, out float fromWorld, out float fromShips) {
    ao = -1.0;
    fromWorld = 0.0;
    fromShips = 0.0;
    vec3 worldPos = rel + vec3(renderOrigin);
    vec2 light = baked;
#ifdef VS_DYNAMIC_LIGHT
    if (takesWorldLight) {
        VsLightAo world;
        // A section not tracked yet leaves what is baked.
        if (vs_lightSmooth(worldPos, normal, world)) {
            ao = world.ao;
            fromWorld = world.light.x;
#if defined(VS_SHIP_ON_SHIP) && defined(VS_FLOOD_GRID)
            // Less what hulls keep from this face. Only of the world's light: the ship's own torches are its own.
            if (u_VsFloodGridValid != 0) {
                vec2 flooded = vsf_asksFlood() ? vsf_deficitShip(worldPos, normal) : vec2(0.0);
                float shade = max(world.light.y + ships.x - 15.0, 0.0);
                world.light = max(world.light - vec2(flooded.x * v_VsShadeFlood.z, mix(shade, flooded.y, v_VsShadeFlood.x)), vec2(0.0));
            }
#endif
            // Block light is the ship's own or the world's. Sky light is the world's: in the shipyard it is always day.
            light = vec2(max(world.light.x, baked.x), world.light.y);
        }
    }
#endif
#ifdef VS_SHIP_ON_SHIP
    fromShips = ships.y;
#ifdef VS_FLOOD_GRID
    // Another ship's lamps on this one: from that ship's own box, and the flood where something is in the way. This ship's own
    // light is baked into it. u_VsFloodGridValid is 2 when some ship gives off light; the flood has none to read otherwise.
    if (u_VsFloodGridValid > 1 && v_VsShadeFlood.y > 0.0) {
        fromShips = mix(fromShips, max(vsf_floodShip(worldPos, normal), 0.0), v_VsShadeFlood.y);
    }
#endif
    light.x = max(light.x, fromShips);
#endif
    return light;
}
#endif
