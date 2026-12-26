// For autotest/ship_images.txt (ShipImageHooks): one colour per block of the ship, so a wrong shipPos shows.
vec3 cell = floor(shipPos - 0.01);
vec3 paint = mod(cell.x + cell.y + cell.z, 2.0) < 0.5 ? vec3(1.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
color = vec4(mix(color.rgb, paint * dot(color.rgb, vec3(0.4)), params.x), color.a * params.y);
