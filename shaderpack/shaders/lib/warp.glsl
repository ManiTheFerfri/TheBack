// Level 2 Z-twist vertex warp around world (0.5, 21.5, 0.0).
// Ported from upstream warp_solid.vsh:56-75.

vec3 applyLevel2Warp(vec3 playerPos, float warpAngle) {
    float dist = playerPos.z * 0.03 * sin(warpAngle * 200.0);
    vec3 worldPos = playerPos + cameraPosition;
    worldPos -= vec3(0.5, 21.5, 0.0);
    float c = cos(dist);
    float s = sin(dist);
    worldPos = vec3(
        worldPos.x * c - worldPos.y * s,
        worldPos.y * c + worldPos.x * s,
        worldPos.z
    );
    worldPos += vec3(0.5, 21.5, 0.0);
    return worldPos - cameraPosition;
}

bool shouldApplyLevel2Warp(WorldDayState ws) {
    return ws.levelId == 3 && !ws.isCutscene && ws.overlayState != 6 && ws.warpAngle > 0.00001;
}
