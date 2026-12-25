# Phase 5 — Entities (SkinWalker, Smiler, Walker), Server-Side FABRIK IK & Optional SVC

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. All IK segment lengths, rest offsets, AI priorities, timing constants, and DSP formulas below are verified verbatim against `upstream/`.

**Goal:** Implement the server-side FABRIK IK engine (`TargetReachingIKChain`, `BendReachingIKChain`, `ServerLimb`) driving BetterModel `3.7+` (`EntityTracker` / `RenderedBone`) rigs at 20 TPS, complete SkinWalker (invisible Paper `Husk` `Mob` carrier with `Mob#getPathfinder()` + BetterModel `PlayerLimb` human disguise with live captured-player skin & `t=0..220` `transition` animation → `skin_walker_final` BetterModel IK rig at `t=220` + capture/suspicion/reveal/release + 6 goals + jumpscare/locks/taunts + `/skinwalker`/`/release`), `Billboard.VERTICAL` `2.75m` Smiler (exact `+1.375` Y center & `+1.7` stare eye Y, 30t/20t alpha frames, stare dispel, server-authoritative glitch damage), Walker (26-ray avoidance/tilting + 6-leg 9-ray IK + BetterModel 52-bone rig), and the optional Simple Voice Chat soft-dep module (`BukkitVoicechatService`, thread-safe UDP handoff, `0.8×` PCM resampling).

**Architecture:** Entities run cleanly on Paper's main tick loop using BetterModel `3.7+` (`kr.toxicity.model.api.BetterModel` → `EntityTracker` → `RenderedBone`) for BOTH SkinWalker (invisible silent no-burn Paper `Husk` `Mob` carrier with `Bukkit.getMobGoals().removeAllGoals(husk)` — NEVER `husk.setAI(false)`, which disables `Mob#getPathfinder()` and gravity! — paired with disguised `PlayerLimb` / custom `skin_walker_disguise.bbmodel` locked by Phase 0 Spike 3 → `skin_walker_final` IK rig) and Walker (invisible carrier with `setGravity(false)`, `setCollidable(false)`, `setInvulnerable(true)` — or a lightweight non-`Mob` carrier such as an `ArmorStand`/`Interaction` anchor since Walker uses custom 26-ray wall/ceiling physics with no `Pathfinder` — paired with the `walker` 52-bone IK rig), and a single `ItemDisplay` (`Billboard.VERTICAL`) for Smiler. Using an invisible Paper `Husk` `Mob` + BetterModel gives SkinWalker real `Mob#getPathfinder()` maze navigation, native live Mojang skins, AND full `1.21.1–26.x` compatibility with ZERO PacketEvents/NMS/Mannequin hacks! All security-sensitive checks (SkinWalker FOV capture, 6m look suspicion, Smiler LOS glitch & damage) are 100% server-authoritative!

**Tech Stack:** Java 25, Paper API, JOML (`Vector3d`, `Quaterniond`, `Quaternionf`), BetterModel `3.7+` API, Simple Voice Chat API (soft-depend), JUnit 5.

**Spec:** [`project.md`](../../project.md) §9, §12, §13, §14 (Phase 5).

---

### Task 5.1: Server-Side FABRIK IK Solver, `ServerLimb` Gait Engine & `SvcBridge` Contract

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/IKSegment.java` (`Vector3d pos`, `double length`)
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/IKChain.java` (`MAX_ITERATIONS=10`, `TOLERANCE=0.01`, `solve`, `iterate`, `reachForwards`, `reachBackwards`, `extendFully`)
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/TargetReachingIKChain.java` (SkinWalker pre-stretch: `flatDir = normalize(flat(target - base))`, stretch pos = `base + flatDir * maxLength + (0, maxLength, 0)`)
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/BendReachingIKChain.java` (Walker pre-stretch along `upDirection`: `flatTargetDir = normalize(target - base + up*3)`, `newPos = base + flatTargetDir*2 + up*maxLength`)
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/ServerLimb.java` (4-tick parabolic step `t += 0.3`, `h(t) = -a*t^2 + (yOff + a)*t` with `a = 2.0`, adjacent leg lock `[i-2, i+2, i^1]`, teleport snap at `>= 5 * maxLength`, step sound callback!)
- Create: `theback-plugin/src/main/java/com/theback/entity/ik/BoneTransformMath.java` (exact `MowzieGeoBone.moveTo` port: transforms world `from`/`to` into entity-local space via `-180 + bodyYaw` rotation `MowzieGeoBone.java:210-215`, then computes `Quaternionf.rotateTo((0,0,1), normalize(facing - to))` with identity guard `dot > 0.9999999f` and antiparallel `180°` guard `dot < -0.9999999f`!)
- Create: `theback-plugin/src/main/java/com/theback/compat/svc/SvcBridge.java` (zero-SVC-dependency `public interface SvcBridge` with nested `final class NoopSvcBridge implements SvcBridge` default and nested `final class DelegatingSvcBridge implements SvcBridge` holder wrapping `AtomicReference<SvcBridge>` initialized to `new NoopSvcBridge()` — both implicitly `public static`, referenced as `SvcBridge.NoopSvcBridge` and `SvcBridge.DelegatingSvcBridge` so `com.theback.TheBackPlugin` can hold and instantiate `SvcBridge.DelegatingSvcBridge` across packages without adding a new `.java` file: `boolean isAvailable()`, `double getSpeakingTime(UUID)`, `boolean isSpeaking(UUID)`, `void setMuted(UUID, boolean)`, `void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm)`, `void stopChannel(UUID entityId)` — created BEFORE Task 5.2 so `SkinWalkerManager` & `VisibilityTracker` / `SpeakGoal` hold the delegating bridge cleanly and seamlessly switch to Task 5.5's live `SimpleVoiceChatPlugin` whenever `voicechat` enables!)
- Test: `theback-plugin/src/test/java/com/theback/entity/ik/FabrikIkTest.java`

**Interfaces:**
- Consumes: `org.joml.*`.
- Produces: Pure-Java IK & stepping engine + `SvcBridge`/`NoopSvcBridge` contract used by Tasks 5.2 (SkinWalker), 5.4 (Walker), and 5.5 (live SVC plugin).

**Upstream References:** `IKChain.java:12-116`, `StretchingIKChain.java:24-33`, `TargetReachingIKChain.java:16-22`, `BendReachingIKChain.java:20-47`, `ServerLimb.java:49-218`, `MowzieGeoBone.java:203-239`.

- [ ] **Step 1: Write failing test `FabrikIkTest.java`**

Assert:
1. `TargetReachingIKChain` with SkinWalker lengths `[0.65, 0.9, 1.1, 0.9]` (`maxLength = 3.55`):
   - Reachable target `(2.0, -1.0, 1.5)` from base `(0, 0, 0)` converges to `< 0.01` error within `<= 10` iterations, every segment maintains exact length within `1e-5`, and knee bends upward (`seg[1].y > base.y` or mid-joints bend toward `+Y`).
   - Out-of-reach target `(10.0, 0.0, 0.0)` runs 1 iteration and extends cleanly to `maxLength = 3.55` without `NaN`!
2. `BendReachingIKChain` with Walker front `[0.7, 0.93, 1.98, 1.92, 2.0]` (`7.53`) and rear `[0.7, 1.3, 2.1, 2.1, 1.98, 2.3]` (`10.48`) converges within `0.01` for arbitrary `upDirection` (including upside-down ceiling `(0, -1, 0)`!).
3. `ServerLimb`:
   - `t=0` → `oldTarget`; `t=0.5` → midpoint XZ + `yOff*0.5 + 0.5` peak lift (`a=2.0`); completes in 4 ticks (`0.3, 0.6, 0.9, 1.2 >= 1.0`) and invokes `onStep` once!
   - Adjacent lock: while `leg0` is mid-step, `leg1` (horizontal `0^1`) and `leg2` (back `0+2`) do NOT advance; `leg3` (diagonal) CAN advance!
   - Teleport snap: target `>= 5 * maxLength` snaps immediately without walking.
4. `BoneTransformMath`: antiparallel vector `(0, 0, -1)` rotates cleanly `180°` without `NaN`!

- [ ] **Step 2: Implement `IKSegment`, `IKChain`, `TargetReachingIKChain`, `BendReachingIKChain`, `ServerLimb`, `BoneTransformMath`, and `SvcBridge` (`NoopSvcBridge`)**
- [ ] **Step 3: Run `FabrikIkTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.ik.FabrikIkTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/entity/ik/ theback-plugin/src/main/java/com/theback/compat/svc/SvcBridge.java theback-plugin/src/test/java/com/theback/entity/ik/
git commit --no-verify -m "feat: port server-side FABRIK IK chains, ServerLimb parabolic gait, bone math, and SvcBridge interface"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.ik.FabrikIkTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `MAX_ITERATIONS = 10`, `TOLERANCE = 0.01`, `t += 0.3`, `a = 2.0`.
- [ ] Adjacent lock uses `[i-2, i+2, (i%2==0 ? i+1 : i-1)]`.
- [ ] Zero `NaN` on coincident points or antiparallel `(0,0,-1)` direction vectors.

---

### Task 5.2: SkinWalker (`Husk` Carrier + BetterModel `PlayerLimb` Disguise & `skin_walker_final` IK, 6 Goals, Jumpscare/Taunts, `/skinwalker` & `/release`)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/entity/skinwalker/SkinWalkerState.java` (capture, suspicion, reveal ticks `0..220`, trueFormTime `0..1200`, release ticks `0..105`, jumpscare timer `0..14000ms`, taunt counters)
- Create: `theback-plugin/src/main/java/com/theback/entity/skinwalker/SkinWalkerBetterModelRig.java` (attaches to invisible silent `Husk` carrier via `kr.toxicity.model.api.BetterModel` + `BukkitAdapter.adapt(carrier)`:
  - **Disguised & Reveal `t=0..220`:** spawns whichever disguise rig is **locked by Phase 0 Spike 3** — either BetterModel **`PlayerLimb`** (`BetterModel.limb("steve")` or `"alex"`) if Spike 3 confirms it plays the `11.0s` (`220t`) `transition` animation with live player skin binding, OR a custom **`skin_walker_disguise.bbmodel`** capable of playing the `11.0s` (`220t`) `transition` animation with live captured-player skin binding (zero static-texture swap hacks!) — clamps `|headYaw - bodyYaw| <= 50°` with `easeInOutCubic` look smoothing, and plays the baked `11.0s` (`220t`) `transition` reveal animation during `t=0..220`!
  - **True Form `t >= 220`:** closes disguise `EntityTracker`, spawns `BetterModel.model("skin_walker_final")` `EntityTracker` on the same `Husk` carrier (torso/head/4 spider legs + fullbright `headwear` eyes `Brightness(15, 15)`), pushes 4-leg `TargetReachingIKChain` `RenderedBone` transforms + torso bob `(avg(4 limbs) - pos) * 0.2f` + `+35°` head pitch every tick using the exact Phase 0 Spike 3 verified `RenderedBone` transform API!)
- Create: `theback-plugin/src/main/java/com/theback/entity/skinwalker/SkinWalkerAi.java` (drives the invisible `Husk` carrier — clearing vanilla AI goals with **`Bukkit.getMobGoals().removeAllGoals(husk)`**, NEVER `husk.setAI(false)`, which disables `Mob#getPathfinder()` and gravity! — via Paper `Mob#getPathfinder().moveTo(...)` (import `com.destroystokyo.paper.entity.Pathfinder`, NOT `org.bukkit.entity.Pathfinder`) — real maze wall pathfinding with ZERO NMS hacks! — plus `SlightlyBetterMobNavigation` direct-LOS bypass when collider raycast misses, running all 2 target selectors + 6 behavior goals cleanly in a priority tick loop!)
- Create: `theback-plugin/src/main/java/com/theback/entity/skinwalker/SkinWalkerManager.java` (Level 0 capture scanner honoring `config.entities().skinwalker().requireMinPlayers()` & `captureWithoutSvc()`, `6.0m` look suspicion, reveal/release timelines, `0..14s` jumpscare dual Iris `worldDay` `3/4/5` + vanilla Unicode Title `\uE000`/`\uE002`/`\uE003`, chat/command/inventory/spectator locks, post-jumpscare flavor text & `t=100/135/300` taunts, death handler fixing upstream NPE & release race!)
- Create: `theback-plugin/src/main/java/com/theback/command/SkinwalkerCommand.java` (`/skinwalker <target>` & `/release <target>`, null-safe on `activeSkinWalkerEntity`!)
- Test: `theback-plugin/src/test/java/com/theback/entity/skinwalker/SkinWalkerStateMachineTest.java`

**Interfaces:**
- Consumes: `TargetReachingIKChain`, `ServerLimb`, `FlickerEngine`, `FlashlightManager`, `WorldDayShaderChannel`, `WorldEventScheduler.getIntercomCount()`, `VisibilityTracker`, `AmbienceScheduler`, `TheBackConfig`, `SvcBridge` (from Task 5.1; backed by `NoopSvcBridge` until Task 5.5 wires `SimpleVoiceChatPlugin`).
- Produces: `SkinWalkerManager` (wired in `TheBackPlugin`, invoked on Level 0 tick + death/quit/chat/command/inventory events).

**BetterModel `3.7+` Reference Pattern (exact package names — NEVER invent `ModelEntity`!):**
```java
import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.bone.RenderedBone;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.TrackerModifier;

EntityTracker tracker = BetterModel.model("skin_walker_final")
    .map(renderer -> renderer.create(BukkitAdapter.adapt(carrier), TrackerModifier.DEFAULT))
    .orElseThrow();
RenderedBone bone = tracker.bone("seg1_leg1");
// Apply exact bone transform method verified via javap in Phase 0 Spike 3!
```

**Upstream References:** `WorldEvents.java:105-272`, `SkinWalkerEntity.java:74-438`, `SkinWalkerModel.java:35-65`, `SkinWalkerComponent.java:37-51`, `SkinWalkerRenderer.java:122-138, 226-253`, all 8 goal classes in `entity/ai/goals/`, `SkinwalkerJumpscare.java:21-60`, `SkinWalkerCapturedFlavorText.java:9-84`, `SkinwalkerCommand.java:25-105`.

- [ ] **Step 1: Write failing test `SkinWalkerStateMachineTest.java`**

Assert:
1. Capture preconditions & target selection (exact `WorldEvents.java:195-275` parity):
   - Blocked when `intercomCount < 2` OR `players < config.requireMinPlayers()` (default `2`) OR `done == true` OR another non-creative/spectator player within 50m has FOV (`<= 70°`) + LOS to target OR **`svcBridge.isSpeaking(target)` is `true`**!
   - When SVC is available (`svcBridge.isAvailable() == true`): rejects any eligible candidate currently speaking (`isSpeaking == true`), and among all unseen, non-speaking eligible players selects the one with the **lowest `svcBridge.getSpeakingTime(uuid)`** (add explicit unit tests verifying (a) a currently speaking candidate is rejected even with the lowest `speakingTime`, and (b) among 3 unseen non-speaking candidates with speaking times `[0.5, 0.1, 0.3]`, the `0.1` candidate is chosen!).
   - When SVC is absent (`svcBridge.isAvailable() == false`): falls back to random unseen candidate ONLY if `config.entities().skinwalker().captureWithoutSvc() == true` (returns no capture if `false`).
2. `maxSuspicion == 1800 + 900 * (players - 1)` (e.g., `2700` for 2 players, `3600` for 3 players).
3. `6.0m` crosshair look inside `15×15×15` box decrements `lookDelay` `60 → 0`, then adds `+1/t`; player melee hit adds `+100`; reveal triggers at `age >= 2400 || suspicion > maxSuspicion`.
4. Exact reveal schedule: `t=0` plays `transition` animation on **disguise `PlayerLimb` rig**; `t=9` `skinwalker_bone_crack`, `t=39` `skinwalker_bone_crack_long`, `t=99` `skinwalker_reveal`, `t=110` L0 `FLICKER`, `t=195` L0 `OFF` + flashlights OFF, `t=220` L0 `ON` + swaps to `skin_walker_final` `trueForm=true` + chase!
5. Exact release schedule (`trueFormTime >= 1200` OR kill): `t=1` `FLICKER`, `t=80` `OFF` + blackScreen + `skinwalker_release` + restore gamemode + flashlights OFF + discard, `t=105` `ON` + clear flags + **`releaseTick` resets to `0`** (proving a second `/skinwalker` capture works cleanly, fixing upstream's `WorldEvents.tick` bug!).
6. Jumpscare timeline: `0..2000ms` `overlayState=3` (`jumpscareBlack`) + `theback:jumpscare` + stop all other sounds; `2000..12000ms` `overlayState=4` (`creepyFace1`); `12000..14000ms` `overlayState=5` (`creepyFace2`); `>= 14000ms` `beingCaptured=false`, `overlayState=0`.
7. Post-jumpscare locks & reachable vanilla taunts: chat blocked (`"No one can hear you scream"`, setting `shownTriedToChatText = true`) and commands blocked EXCEPT substring `"release"`. Note honestly that on a zero-mod vanilla client in `SPECTATOR`, opening one's own inventory (`E`) and Pause→Disconnect send **zero packets** to the server; therefore count distinct server-observable spectator attempts (`PlayerInputEvent`, `PlayerStopSpectatingEntityEvent`, `PlayerSwapHandItemsEvent` `F`, `PlayerDropItemEvent` `Q`, `PlayerItemHeldEvent`) toward `textCount` (printing the flavor messages — e.g. `"That isn't your inventory anymore"` / escape-attempt flavor lines — on each distinct blocked action), and fire the `t=100`, `t=135`, `t=300` taunts with exact `en_us.json` strings once `textCount >= 2 && !shownTriedToChatText` (OR `textCount >= 1` after a cooldown if only movement/dismount input is pressed) so the iconic taunts are genuinely reachable on vanilla clients!

- [ ] **Step 2: Implement `SkinWalkerState`, `SkinWalkerBetterModelRig`, `SkinWalkerAi`, `SkinWalkerManager`, and `SkinwalkerCommand`**

Exact AI parameters to verify verbatim:
- Hitbox `0.6 × 2.0`, `MOVEMENT_SPEED = 0.32`, `ATTACK_DAMAGE = 12.0` using **vanilla mob melee damage** (matching upstream `ModDamageTypes.java`, which only defines `acid_water` and `smiler` — no custom `skinwalker` damage type!), invulnerable in `trueForm`. **CRITICAL `MAX_HEALTH` Paper `spigot.yml` clamp:** Paper's default `spigot.yml` caps `settings.attribute.maxHealth.max` at `2048.0`, so requesting `10000.0` silently clamps the attribute and calling `husk.setHealth(10000.0)` throws `IllegalArgumentException`! Always read back the clamped value via `AttributeInstance attr = husk.getAttribute(Attribute.MAX_HEALTH)` and call **`husk.setHealth(attr.getValue())`**, AND cancel lethal damage on the SkinWalker carrier before reveal / during `trueForm` (keeping the carrier alive while melee hits still add `+100` suspicion!).
- **Target 1 (`FinalFormActiveTargetGoal`):** range `100`, **farthest visible non-creative/spectator player first**, updates `lastKnownTargetLocation`.
- **Target 2 (`SkinWalkerActiveTarget`):** disguised, range `1000`.
- **Goal 1 (`FinalFormAttackGoal`):** speed `1.15`, falls back to `lastKnownTargetLocation` at speed `1.0`.
- **Goal 2 (`FinalFormIdleGoal`):** notices `visibleToEntity` players within `100` → `skinwalker_notice` (`10.0`) + **`86` ticks (`4300ms`)** delay → chase; else `1/30` per goal-tick 50/50 `skinwalker_ambience` / `skinwalker_sniff` (`10.0`).
- **Goal 3 (`FollowClosestPlayerGoal` & `ActNaturalGoal`):** disguised follow `5..15m` (range `200`, sprint `>15m`), switches to `ActNaturalGoal` `< 5m` (4 behaviors: sneak, strafe `±0.2` 8×, look+punch 4×, lookMult 5×).
- **Goal 4 (`SpeakGoal`):** active disguised & trueForm (pauses during reveal), plays random recorded SVC clip of captured player (invoking `SvcBridge`).
- **Goal 5 (`FinalFormWanderGoal`):** wander at speed `1.0` when idle.
- **SkinWalker 4-leg IK:** rest offsets `(±1.5, 0, ±2.0)`, segment lengths `[0.65, 0.9, 1.1, 0.9]`, `maxDist=1.5`, `stepInFront=1.0`, `maxStandingStillDist=0.1` (`20t`), ground ray `(y+3 → y-10)`, footstep sound `theback:skinwalker_footstep` (`HOSTILE`, vol `10.0f`).

- [ ] **Step 3: Run `SkinWalkerStateMachineTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.skinwalker.SkinWalkerStateMachineTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/entity/skinwalker/ theback-plugin/src/main/java/com/theback/command/SkinwalkerCommand.java theback-plugin/src/main/java/com/theback/TheBackPlugin.java theback-plugin/src/test/java/com/theback/entity/skinwalker/
git commit --no-verify -m "feat: implement SkinWalker disguise NPC, BetterModel IK rig, 6 goals, jumpscare, and /skinwalker + /release"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.skinwalker.SkinWalkerStateMachineTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Look suspicion uses `6.0m` raycast inside `15×15×15` box (server-authoritative!).
- [ ] `FinalFormActiveTargetGoal` sorts **farthest** visible player first.
- [ ] Release resets `releaseTick = 0` and safely handles player death without NPE.
- [ ] `skinwalker_footstep` plays on `ServerLimb` step completion (`vol=10.0f`).

---

### Task 5.3: Smiler (`Billboard.VERTICAL` `2.75m`, 30t/20t Alpha Frames, Stare Dispel & Server Glitch Damage)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/entity/smiler/SmilerInstance.java` (`UUID id`, `Location pos`, `int variant 1..3`, `int age`, `int liveTime=100`, `boolean disappearing`, `int finalTicks=20`, `float maxOpacity`, `ItemDisplay display`)
- Create: `theback-plugin/src/main/java/com/theback/entity/smiler/SmilerManager.java` (L1 `Level1Blackout` spawner `80t` delay `1/10` per player, L324 spawner `>100m && y>60` `80t` delay `100%` rate, `ItemDisplay` spawned at **`pos.y + 1.375`** so the `2.75m` quad sits cleanly `[0.0 .. 2.75]` above floor — NEVER sunk underground! — `Billboard.VERTICAL` scale `(2.75f, 2.75f, 2.75f)` with `Brightness(15, 15)` **+ LabPBR `_s.a = 254` emissive** matching `SmilerModel.java:14` `RenderLayer::getEyes`, swaps `Material.PAPER` `ITEM_MODEL` zero-padded **`theback:smiler_<v>_a<01..10>`** + Legacy CMD `1101..1130` from `carrier-manifest.json` and sets empty item when `opacity <= 0.01f`, stare dispel targeting exact **`pos.y + 1.7`** eye height matching `SmilerEntity.java:97`, server-authoritative LOS glitch `0↔80` + `1.0f/t` `theback:smiler` damage while `glitchTimer >= 0.25f`, immediate L1 discard when lights return `ON`!)
- Test: `theback-plugin/src/test/java/com/theback/entity/smiler/SmilerLogicTest.java`

**Interfaces:**
- Consumes: `FlashlightManager`, `FlickerEngine`, `WorldDayShaderChannel`, `AmbienceScheduler`, `WorldEventScheduler` (hooks `Level1Blackout` tick!).
- Produces: `SmilerManager.spawn(Location)`, `SmilerManager.tickLevel1Blackout(World)`, `SmilerManager.discardAllInWorld(World)`.

**Upstream References:** `SmilerEntity.java:27-112`, `SmilerComponent.java:16-75`, `SmilerRenderer.java:32-50`, `Level1Blackout.java:34-70`, `PlayerComponent.java:409-411, 486-515`, `ClientWrapper.java:89-145`.

- [ ] **Step 1: Write failing test `SmilerLogicTest.java`**

Assert:
1. Fade-in (`age 0..30`): `opacity = min(age / 30f, 1.0f)`, `maxOpacity = opacity`; maps cleanly to alpha frame `1..10`.
2. Fade-out (`disappearing == true`): `finalTicks` decrements `20 → 0`; `opacity = (finalTicks / 30f) * maxOpacity` (snaps from `1.0` to `19/30` on tick 1 of fade-out, matching `SmilerComponent.java:58-64`!).
3. Stare dispel exact dot product: `e = normalize(look).dot(normalize(toSmiler)) > 1.0 - 0.35 / d && canSee && flashlightOn`. Verify looking straight at Smiler `10m` away (`threshold = 0.965`) with flashlight ON dispels; flashlight OFF does NOT dispel; looking `25°` off (`cos 25° = 0.906 < 0.965`) does NOT dispel!
4. Server-authoritative glitch damage (fixes upstream inverted hysteresis!):
   - While Smiler has LOS in `expand(15, 1, 15)`: `glitchTick` ramps `+1/t` up to `80` (`glitchTimer = tick / 80f`); inflicts `1.0f` `theback:smiler` damage every tick where `glitchTimer >= 0.25f` (`tick >= 20`).
   - Breaking LOS: `glitchTick` decays `-1/t` down to `0`; damage stops immediately once `glitchTimer < 0.25f` (no inverted `<= 0.75f` latch!).
5. L324 spawn condition: does NOT spawn at `distSq <= 10000` (`<= 100m`) or `y <= 60`; spawns at `100%` attempt rate every `80t` when `distSq > 10000 && y > 60`.

- [ ] **Step 2: Implement `SmilerInstance` and `SmilerManager`, and wire `Level1Blackout` hook in `TheBackPlugin`**
- [ ] **Step 3: Run `SmilerLogicTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.smiler.SmilerLogicTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/entity/smiler/ theback-plugin/src/main/java/com/theback/TheBackPlugin.java theback-plugin/src/test/java/com/theback/entity/smiler/
git commit --no-verify -m "feat: implement Billboard.VERTICAL Smiler with 30t/20t alpha frames, stare dispel, and server-authoritative glitch damage"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.smiler.SmilerLogicTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `ItemDisplay` uses `Display.Billboard.VERTICAL` (NEVER `CENTER`!), scale `(2.75f, 2.75f, 2.75f)`, `Brightness(15, 15)` + LabPBR `_s.a = 254` emissive (`SmilerModel.java:14` `RenderLayer::getEyes`).
- [ ] Zero BetterModel dependency for Smiler (pure `ItemDisplay` swapping pre-baked alpha models).
- [ ] Uses `theback:smiler` custom damage type (`"%1$s was killed by a Smiler!"`).
- [ ] L1 Smilers immediately discard when `LightState` leaves `BLACKOUT`.

---

### Task 5.4: Walker (26-Ray Physics, 6-Leg 9-Ray `BendReachingIKChain` & BetterModel 52-Bone Rig)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/entity/walker/WalkerPhysics.java` (pure-Java 26-ray obstacle avoidance `3.0m`, 26-ray surface tilting `5.0m` keeping **`Quaterniond upOrientation`** (`new Quaterniond(1, 0, 0, 1)`, `nlerp(..., 0.6)`) strictly distinct from derived **`Vector3d getUpDirection()`** (`upOrientation.transform(new Vector3d(0, 0, 1)).negate().normalize()`), 9-ray ground fan transformed by `upOrientation`, velocity `rotVec * dist * 0.01` capped `< 4.0 b/t`, clamped **`Math.acos(Math.clamp(dot, -1.0, 1.0))`** in `roll` so `|dot| > 1.0` NEVER produces `NaN`!)
- Create: `theback-plugin/src/main/java/com/theback/entity/walker/WalkerController.java` (summon via `/spb summon walker`, carrier sets `setGravity(false)`, `setCollidable(false)`, `setInvulnerable(true)` — or uses a lightweight non-`Mob` carrier such as an invisible `ArmorStand`/`Interaction` anchor since Walker runs custom 26-ray wall/ceiling physics with zero `Pathfinder` usage — follows closest player within `100m` holding `Material.BONE` in main hand, drives BetterModel `walker` 52-bone `EntityTracker` / `RenderedBone` rig: `root` `(yaw, pitch+90, roll)`, fullbright `eyes`, 6 `BendReachingIKChain`s updating `segment{1..5}_leg{1..2}` & `segment{1..6}_leg{3..6}` at 20 TPS, plays `theback:walker_footstep` `HOSTILE` vol `10.0f`!)
- Test: `theback-plugin/src/test/java/com/theback/entity/walker/WalkerPhysicsTest.java`

**Interfaces:**
- Consumes: `BendReachingIKChain`, `ServerLimb`, `BoneTransformMath`, BetterModel `3.7+` API.
- Produces: `WalkerController` + `/spb summon walker` subcommand.

**Upstream References:** `WalkerEntity.java:36-315`, `IKWalkerComponent.java:47-182`, `WalkerRenderer.java:128-145`, `walker.geo.json`.

- [ ] **Step 1: Write failing test `WalkerPhysicsTest.java`**

Assert:
1. All 26 ray directions of `{-1, 0, 1}^3 \ {(0,0,0)}` are distinct unit vectors (`length == 1.0 ± 1e-6`).
2. Obstacle directly in front (`+Z`, distance `1.0m`) repels `getFacingTarget()` away from wall cleanly.
3. Wall to the right (`+X`) tilts `upDirection` via `nlerp(..., 0.6)` smoothly so Walker climbs onto vertical walls!
4. 9-ray ground fan uses the exact 8 tilted vectors `(0,1,-2), (0,-1,-2), (1,0,-2), (-1,0,-2), (-0.5,0.5,-2), (0.5,0.5,-2), (-0.5,-0.5,-2), (0.5,-0.5,-2)` transformed by `upOrientation` plus straight `-10 * getUpDirection()`.
5. Velocity scales as `dist * 0.01` and never exceeds speed `4.0` (`sqDist < 16.0`).
6. Exact 6 rest offsets `(±2.984375, 0, 1.21875)`, `(±5.1875, 0, -1.25)`, `(±3.875, 0, -3.875)` and segment lengths `[0.7, 0.93, 1.98, 1.92, 2.0]` (legs 1–2) & `[0.7, 1.3, 2.1, 2.1, 1.98, 2.3]` (legs 3–6).

- [ ] **Step 2: Implement `WalkerPhysics` and `WalkerController`, wire in `TheBackPlugin`, and add `/spb summon walker` (and `/spb summon smiler`)**
- [ ] **Step 3: Run `WalkerPhysicsTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.walker.WalkerPhysicsTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/entity/walker/ theback-plugin/src/main/java/com/theback/command/SpbCommand.java theback-plugin/src/main/java/com/theback/TheBackPlugin.java theback-plugin/src/test/java/com/theback/entity/walker/
git commit --no-verify -m "feat: implement Walker 26-ray wall-climbing physics, 6-leg 9-ray IK, and BetterModel rig"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.entity.walker.WalkerPhysicsTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Root bone quaternion applies `rotateYXZ(-rad(yaw), -rad(pitch + 90), 0)` then `rotateZ(-rad(roll))`.
- [ ] Walker follows ONLY when player holds `Material.BONE` in main hand within `100m`.
- [ ] `walker_footstep` plays on step completion (`vol = 10.0f`).

---

### Task 5.5: Optional Simple Voice Chat Soft-Dep Module (`demonizeVoice` + `0.8×` Linear PCM Resampling)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/compat/svc/VoiceDsp.java` (pure Java PCM DSP — testable with ZERO SVC dependency! Includes self-contained `highestAudioLevelDb(short[] pcm)` & `dbToPerc(double db)` matching upstream Simple Voice Chat `Utils.dbToPerc(db) = (clamp(db, -127, 0) + 127) / 127` verbatim, since `de.maxhenkel.voicechat.voice.common.Utils` is **NOT** in public `voicechat-api`!)
- Create: `theback-plugin/src/main/java/com/theback/compat/svc/SimpleVoiceChatPlugin.java` (implements `VoicechatPlugin` & `SvcBridge` from Task 5.1; registered exclusively via `SvcBootstrap` when `Bukkit.getPluginManager().isPluginEnabled("voicechat")` is `true`!
  - **CRITICAL THREAD SAFETY:** `MicrophonePacketEvent` fires on SVC's async **UDP thread**! NEVER call `Player.getGameMode()` or mutate non-thread-safe Bukkit/component maps directly inside `MicrophonePacketEvent`! Read cached thread-safe `ConcurrentHashMap<UUID, Boolean> mutedFlags` / `allowCaptureFlags` updated on Paper's main tick, accumulate PCM in `ConcurrentHashMap`, and dispatch `VisibilityTracker.markTalkingTooLoud(uuid)` via `Bukkit.getScheduler().runTask(plugin, ...)`!
  - Uses **`api.fromServerLevel(bukkitWorld)`** (NEVER Fabric's internal `ServerLevelImpl`!) to open `LocationalAudioChannel` in `SpeakGoal` with `VoiceDsp.demonizeAndPitchDown` (`0.8×`) in `trueForm`!
  - Records `40 < frames < 200` clips up to `20`/player fixing upstream overwrite index bug!)
- Create: `theback-plugin/src/main/java/com/theback/compat/svc/SvcBootstrap.java` (isolated static helper holding ALL `de.maxhenkel.voicechat.*` references — `BukkitVoicechatService.class` and `SimpleVoiceChatPlugin` — exposing `static SvcBridge register(TheBackPlugin plugin, VisibilityTracker visibilityTracker)` so `TheBackPlugin.onEnable()` NEVER class-loads `BukkitVoicechatService` when SVC is absent!)
- Modify: `theback-plugin/src/main/java/com/theback/TheBackPlugin.java` (back `SvcBridge` with the nested `SvcBridge.DelegatingSvcBridge` / `AtomicReference<SvcBridge>` initialized to `SvcBridge.NoopSvcBridge` passed into `SkinWalkerManager` & `VisibilityTracker`; in `onEnable()` call `SvcBootstrap.register(this, visibilityTracker)` if `Bukkit.getPluginManager().isPluginEnabled("voicechat")` is already `true`, **AND** register a `PluginEnableEvent` listener that updates the holder via `SvcBootstrap.register(this, visibilityTracker)` when `"voicechat".equals(e.getPlugin().getName())` — ensuring SVC attaches cleanly even if Phase 0 Spike 1 locks `plugin.yml` with `load: STARTUP`, where `TheBackPlugin.onEnable()` runs before `POSTWORLD` `voicechat` — with ZERO `de.maxhenkel.voicechat.*` imports in `TheBackPlugin`)
- Test: `theback-plugin/src/test/java/com/theback/compat/svc/VoiceDspTest.java`

**Interfaces:**
- Consumes: `VisibilityTracker`, `CutsceneManager`, `SkinWalkerManager`.
- Produces: `SvcBridge` (`double getSpeakingTime(UUID)`, `boolean isSpeaking(UUID)`, `void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm)`, `void stopChannel(UUID entityId)`).

**Upstream References:** `BackroomsVoicechatPlugin.java:54-190`, `SpeakGoal.java:132-186`, `project.md` §9.1.

- [ ] **Step 1: Write failing test `VoiceDspTest.java`**

Assert:
1. `applyStutter(pcm, 500, 1000)` holds `pcm[0]` across `[0..499]` and `pcm[1000]` across `[1000..1499]`, leaving `[500..999]` intact.
2. `reverse(pcm)` reverses sample order verbatim.
3. `bitCrush8(pcm)` clears lower 8 bits (`(short) (s & -256)`).
4. **`resamplePitch(pcm, 0.8f)`** produces output length `Math.round(pcm.length / 0.8f)` (`1.25×` longer = exact `0.8×` pitch-down replicating OpenAL `AL_PITCH = 0.8f`!) with smooth linear interpolation and zero clipping/out-of-bounds!
5. Logarithmic dB scale matching upstream Simple Voice Chat `Utils.dbToPerc(db) = (clamp(db, -127, 0) + 127) / 127` (`de.maxhenkel.voicechat.voice.common.Utils`, threshold `0.8` = `-25.4 dB`):
   - `-20 dB` constant signal (`10%` amplitude, `3277` PCM) → `dbToPerc ≈ 0.8425 >= 0.8` (triggers `markTalkingTooLoud`)!
   - `-40 dB` constant signal (`1%` amplitude, `328` PCM) → `dbToPerc ≈ 0.685 < 0.8` (does NOT trigger)!
   - Silence (`0` PCM, `-127 dB`) → `dbToPerc == 0.0`!
6. Clip ring buffer caps at `20` clips per player and overwrites a valid index `0..19` (NEVER uses outer map size!).

- [ ] **Step 2: Implement `VoiceDsp`, `SimpleVoiceChatPlugin`, and `SvcBootstrap`, and wire soft-depend guard in `TheBackPlugin`**

Exact self-contained dB & linear PCM resampler (`0.8×` pitch) in `VoiceDsp`:
```java
public static double highestAudioLevelDb(short[] pcm) {
    double maxRms = 0.0;
    for (int i = 0; i < pcm.length; i += 100) {
        int end = Math.min(i + 100, pcm.length);
        double sumSq = 0.0;
        for (int j = i; j < end; j++) {
            double norm = pcm[j] / 32768.0;
            sumSq += norm * norm;
        }
        maxRms = Math.max(maxRms, Math.sqrt(sumSq / (end - i)));
    }
    return (maxRms <= 1e-7) ? -127.0 : Math.max(-127.0, 20.0 * Math.log10(maxRms));
}

public static double dbToPerc(double db) {
    return Math.clamp((db + 127.0) / 127.0, 0.0, 1.0);
}

public static short[] resamplePitch(short[] input, float pitchRatio) {
    if (input.length == 0 || pitchRatio <= 0f) return new short[0];
    int outLen = Math.max(1, Math.round(input.length / pitchRatio));
    short[] out = new short[outLen];
    for (int i = 0; i < outLen; i++) {
        double srcIdx = i * (double) pitchRatio;
        int idx0 = Math.min((int) srcIdx, input.length - 1);
        int idx1 = Math.min(idx0 + 1, input.length - 1);
        double frac = srcIdx - idx0;
        double sample = input[idx0] * (1.0 - frac) + input[idx1] * frac;
        out[i] = (short) Math.clamp(Math.round(sample), Short.MIN_VALUE, Short.MAX_VALUE);
    }
    return out;
}
```
Exact Paper SVC registration (CRITICAL — keep `BukkitVoicechatService.class` and `SimpleVoiceChatPlugin` completely out of `TheBackPlugin.java` so the JVM never throws `NoClassDefFoundError` when Simple Voice Chat is absent, AND support late-enabling `POSTWORLD` `voicechat` when `TheBackPlugin` runs at `load: STARTUP`!):
```java
// In SvcBridge.java (zero de.maxhenkel.voicechat.* imports!):
public interface SvcBridge {
    // ... interface methods + nested `final class NoopSvcBridge implements SvcBridge` ...

    // Nested inside `public interface SvcBridge` (implicitly `public static`, matching `SvcBridge.NoopSvcBridge`),
    // so `com.theback.TheBackPlugin` can hold and instantiate `SvcBridge.DelegatingSvcBridge` across packages.
    final class DelegatingSvcBridge implements SvcBridge {
        private final AtomicReference<SvcBridge> delegate = new AtomicReference<>(new NoopSvcBridge());

        public void setDelegate(SvcBridge bridge) { delegate.set(Objects.requireNonNull(bridge)); }
        @Override public boolean isAvailable() { return delegate.get().isAvailable(); }
        @Override public double getSpeakingTime(UUID id) { return delegate.get().getSpeakingTime(id); }
        @Override public boolean isSpeaking(UUID id) { return delegate.get().isSpeaking(id); }
        @Override public void setMuted(UUID id, boolean muted) { delegate.get().setMuted(id, muted); }
        @Override public void playClipAt(UUID captured, Location pos, boolean trueForm) { delegate.get().playClipAt(captured, pos, trueForm); }
        @Override public void stopChannel(UUID entityId) { delegate.get().stopChannel(entityId); }
    }
}

// In TheBackPlugin.onEnable() (ZERO de.maxhenkel.voicechat.* imports!):
// `this.svcBridge` is a `SvcBridge.DelegatingSvcBridge` (AtomicReference<SvcBridge> initialized to SvcBridge.NoopSvcBridge)
// shared with SkinWalkerManager / VisibilityTracker so they automatically see the live bridge on enable.
if (Bukkit.getPluginManager().isPluginEnabled("voicechat")) {
    this.svcBridge.setDelegate(SvcBootstrap.register(this, visibilityTracker));
}
Bukkit.getPluginManager().registerEvents(new Listener() {
    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        if ("voicechat".equals(event.getPlugin().getName()) && !svcBridge.isAvailable()) {
            svcBridge.setDelegate(SvcBootstrap.register(TheBackPlugin.this, visibilityTracker));
        }
    }
}, this);

// In SvcBootstrap.java (isolated helper — ONLY class-loaded when voicechat is enabled):
public final class SvcBootstrap {
    private SvcBootstrap() {}

    public static SvcBridge register(TheBackPlugin plugin, VisibilityTracker visibilityTracker) {
        BukkitVoicechatService svc = Bukkit.getServicesManager().load(BukkitVoicechatService.class);
        if (svc == null) return new SvcBridge.NoopSvcBridge();
        SimpleVoiceChatPlugin vcPlugin = new SimpleVoiceChatPlugin(plugin, visibilityTracker);
        svc.registerPlugin(vcPlugin);
        return vcPlugin;
    }
}
```

- [ ] **Step 3: Run `VoiceDspTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.compat.svc.VoiceDspTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/compat/svc/ theback-plugin/src/main/java/com/theback/TheBackPlugin.java theback-plugin/src/test/java/com/theback/compat/svc/
git commit --no-verify -m "feat: add optional Simple Voice Chat soft-dep with demonizeVoice and 0.8x PCM pitch-down"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.compat.svc.VoiceDspTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Neither `SvcBootstrap`, `BukkitVoicechatService`, nor `SimpleVoiceChatPlugin` is class-loaded when `Bukkit.getPluginManager().isPluginEnabled("voicechat")` is `false` (zero `de.maxhenkel.voicechat.*` references in `TheBackPlugin`), AND `PluginEnableEvent` cleanly attaches `SvcBootstrap.register(...)` into the `AtomicReference<SvcBridge>` holder if `voicechat` enables after `TheBackPlugin` (e.g., `load: STARTUP`).
- [ ] `resamplePitch(pcm, 0.8f)` produces exact `1.25×` output length with smooth linear interpolation and zero clipping.
- [ ] Clip ring buffer overwrites index `0..19` (fixing upstream map-size index bug).

---

## Phase 5 Test Gate

1. `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` → ALL Phase 1–5 JUnit tests PASS, jar `< 5 MB`, boots cleanly **BOTH with and without** Simple Voice Chat plugin installed!
2. **Real `1.21.11` Vanilla Client Entity Verification:**
   - **Smiler:** `/backroomsevent blackout` in Level 1 (or `/spb summon smiler`) → cylindrical `Billboard.VERTICAL` `2.75m` glowing Smiler fades in over `30t`, triggers glitch audio + damage after `20t` LOS, dispels in `20t` when staring with flashlight ON!
   - **Walker:** `/spb summon walker`, hold a `BONE` → 6 articulated BetterModel legs step with 4-tick parabolic gait and climb walls/ceilings via 26-ray tilt + `walker_footstep` sounds!
   - **SkinWalker (2 clients, with & without SVC):** Trigger `/skinwalker <p1>` (and organic L0 capture after 2 intercoms) → `<p1>` sees full 14s jumpscare + spectator camera locked + chat/inventory blocked + taunts after 2 tries; `<p2>` sees disguised NPC with `<p1>`'s skin & no nametags → stares `6m` → triggers `220t` reveal (bone cracks, flicker, blackout, BetterModel 4-leg spider true form, chase music) → `1200t` release restores `<p1>` cleanly! If SVC installed, `<p2>` hears `<p1>`'s recorded voice normal while disguised and demonized + `0.8×` pitched down in true form!

## Phase 5 Review Gate

- [ ] Server boots with ZERO `NoClassDefFoundError` / `ClassNotFoundException` when Simple Voice Chat jar is absent.
- [ ] All player nametags are hidden inside Backrooms.
- [ ] Smiler uses `Billboard.VERTICAL` (`2.75m`) and server-authoritative glitch damage (zero C2S trust).
- [ ] SkinWalker `/release` works cleanly even if entity is null, and a 2nd capture runs the full 105t release timeline cleanly.
- [ ] Walker 6-leg IK + 26-ray avoidance run at 20 TPS with `< 2 ms` MSPT overhead.
