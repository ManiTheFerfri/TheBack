#include "/lib/config_generated.glsl"

uniform int heldItemId;
uniform int heldItemId2;

struct WorldDayState {
    float warpAngle;        // [0 .. 0.03141592] (0.0 when isCutscene || overlayState == 6)
    float staticProgress;   // [0.0 .. 1.0] (nonzero ONLY when !isCutscene && overlayState == 6)
    float cutsceneRollRad;  // [-PI .. +PI] (nonzero ONLY when isCutscene)
    float glitchTime;       // [0 .. 1.0] or [1.0 .. 4.0]
    int   overlayState;     // 0..7
    int   lightState;       // 0=ON, 1=FLICKER, 2=OFF, 3=BLACKOUT
    bool  flashlightOn;
    bool  isCutscene;
    int   levelId;          // 0=OW, 1=L0, 2=L1, 3=L2, 4=Pool, 5=InfField, 6=L324
};

WorldDayState decodeWorldDay(int wd, int wt) {
    WorldDayState s;
    s.warpAngle = 0.0;
    s.staticProgress = 0.0;
    s.cutsceneRollRad = 0.0;
    s.glitchTime = 0.0;
    s.overlayState = 0;
    s.lightState = 0;
    s.flashlightOn = (heldItemId == 10002) || (heldItemId2 == 10002);
    s.isCutscene = false;
    s.levelId = 0;

    #if USE_WORLDTIME_FALLBACK == 1
    int fbLevel = wt & 7;
    if (wd == 0 && fbLevel >= 1 && fbLevel <= 6) {
        s.levelId = fbLevel;
        if (fbLevel == 4 || fbLevel == 5) {
            // Sunlit Poolrooms (4) & Infinite Field (5): `x & 2` selects the mode.
            int x = wt >> 3;
            if ((x & 2) == 0) {
                // NORMAL: worldTime itself is already a valid solar time (circular delta <= 16
                // ticks / 0.24 deg, including the 23999->0 wrap), and x bit 0 carries flashlightOn
                // -> overlayState/staticProgress stay 0.
                // overlayState == 6 (player-model-only respawn static) is intentionally NOT carried
                // on sunlit levels in fallback mode: the sky is visible, so the sun must stay valid.
                s.flashlightOn = ((x & 1) != 0) || s.flashlightOn;
                s.overlayState = 0;
                s.staticProgress = 0.0;
                return s;
            }
            // PAYLOAD: a full-screen overlay (1,2,3,4,5,7) hides the sky, so solar time is absent.
            int oIdx = (x >> 2) & 7;
            s.overlayState = (oIdx == 0) ? 1 : (oIdx == 1) ? 2 : (oIdx == 2) ? 3
                         : (oIdx == 3) ? 4 : (oIdx == 4) ? 5 : (oIdx == 5) ? 7 : 0;
            s.staticProgress = 0.0;
            return s;
        }
        if (fbLevel == 3) {
            // Level 2 dedicated layout: carries independent warpAngle (0..31) & glitchTimer (0..10)!
            int payload = wt >> 3;
            s.flashlightOn = ((payload & 1) != 0) || s.flashlightOn;
            int l2ov = (payload >> 1) & 3;
            s.overlayState = (l2ov == 3) ? 6 : l2ov;
            int v = payload >> 3;
            if (s.overlayState == 6) {
                s.staticProgress = float(min(v, 255)) / 255.0;
            } else {
                int warpQ5  = v & 31;
                int glitchQ = min(v >> 5, 10);
                s.warpAngle  = (float(warpQ5) / 31.0) * 0.03141592;
                s.glitchTime = float(glitchQ) / 10.0;
            }
            return s;
        }
        // Non-sunlit L0 (1), L1 (2), L324 (6): 10-bit base + aux in [0..22]
        int aux = (wt >> 10) & 31;
        s.lightState   = (wt >> 3) & 3;
        s.flashlightOn = (((wt >> 5) & 1) != 0) || s.flashlightOn;
        s.isCutscene   = ((wt >> 6) & 1) != 0;
        s.overlayState = (wt >> 7) & 7;
        if (s.isCutscene) {
            s.cutsceneRollRad = radians((float(min(aux, 22)) / 22.0) * 360.0 - 180.0);
        } else if (s.overlayState == 6) {
            s.staticProgress = float(min(aux, 22)) / 22.0;
        } else if (aux <= 15) {
            s.glitchTime = float(aux) / 15.0;
        } else {
            s.glitchTime = 1.0 + float(min(aux, 22) - 15) * (3.0 / 7.0);
        }
        return s;
    }
    #endif

    int b07     = wd & 255;
    int glitchQ = (wd >> 8) & 31;
    s.glitchTime   = (glitchQ <= 24)
        ? (float(glitchQ) / 24.0)
        : (1.0 + float(glitchQ - 24) * (3.0 / 7.0));
    s.overlayState = (wd >> 13) & 7;
    s.lightState   = (wd >> 16) & 3;
    s.flashlightOn = (((wd >> 18) & 1) != 0) || s.flashlightOn;
    s.isCutscene   = ((wd >> 19) & 1) != 0;
    s.levelId      = (wd >> 20) & 7;

    if (s.isCutscene) {
        s.cutsceneRollRad = radians((float(b07) / 255.0) * 360.0 - 180.0);
    } else if (s.overlayState == 6) {
        s.staticProgress = float(b07) / 255.0;
    } else {
        s.warpAngle = (float(b07) / 255.0) * 0.03141592;
    }
    return s;
}

int resolveLevelId(WorldDayState ws) {
    return ws.levelId;
}
