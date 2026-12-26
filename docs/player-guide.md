# TheBack — Player Guide

Welcome to **TheBack**, a server-side port of *SP-Backrooms Revamped* playable on a completely vanilla Minecraft client.

---

## 1. Joining the Server (Zero Required Mods)

You do **not** need Fabric, Forge, NeoForge, or any client mods to play.

1. Add the server to your Minecraft Multiplayer list.
2. Click **Edit**, set **Server Resource Packs** to **Enabled**, and join.
3. The server automatically sends two stacked resource packs:
   - **Core Pack** — custom blocks, props, textures, sounds, flashlight models, and stamina HUD glyphs (matched automatically to your Minecraft version).
   - **BetterModel Pack** — custom animated entities (Walkers and SkinWalkers).

> [!IMPORTANT]
> Keep **Server Resource Packs** set to **Enabled**. If you decline or fail to load a required pack, servers running with `require-pack: true` will disconnect you with a message naming the missing pack slot so you don't see broken textures.

---

## 2. Optional Iris `1.21.11` Shader Pack

For the full atmospheric look—custom PBR surfaces, volumetric lighting, reflections, dynamic fog, and VHS post-processing—install **Iris + Sodium** for Minecraft **`1.21.11`**, then drop the matching shader zip into your `.minecraft/shaderpacks/` folder:

| Shader Pack Zip | Best For | OpenGL Requirement |
|---|---|---|
| **`TheBack-Shaders-Cinema-GL43.zip`** | Windows & Linux desktops with modern GPUs | **OpenGL 4.3+** (compute shaders, SSBOs, custom images, reversed culling) |
| **`TheBack-Shaders-Compat-GL41.zip`** | **macOS**, older GPUs, or low-end hardware | **OpenGL 4.1** (no compute shaders, SSBOs, or custom images) |

1. Open **Options → Video Settings → Shader Packs…**.
2. Select either **`TheBack-Shaders-Cinema-GL43.zip`** or **`TheBack-Shaders-Compat-GL41.zip`**.
3. On `Cinema-GL43`, you can pick from the built-in Iris profiles (`CINEMA`, `HIGH`, `MEDIUM`, `PERFORMANCE`) and tweak options in the Shader Pack Settings screen.
4. **Live Reload:** Press **`R`** at any time to reload shaders without restarting Minecraft.

> [!NOTE]
> Even with TheBack's shader pack enabled, **the Overworld remains completely untouched**—Backrooms shading activates only inside Backrooms dimensions. Live GUI shader checks on real clients are tracked as `PENDING_HUMAN_VISUAL_QA` in the repo QA docs.

---

## 3. Controls

| Action | Key / Input | Notes |
|---|---|---|
| **Toggle Flashlight** | **Right-Click** (air or block) **OR** **`F`** (Swap Offhand) | Works when holding the flashlight in either hand. Keeping `F` as the swap-key toggle leaves **`R`** free for Iris shader reload! |
| **Reload Iris Shaders** | **`R`** *(Iris default)* | Hot-reloads the active shader pack without restarting the game. |
| **Leave Backrooms** | `/spb leave` | Available to players when not blocked by `stuck_in_the_backrooms`, cutscenes, death/void sequences, or SkinWalker capture. |

*(If a server disables `mechanics.flashlight-swap-offhand-toggle`, use **Right-Click** to toggle your flashlight.)*

---

## 4. Entering the Backrooms

1. In the **Overworld**, **suffocate inside an occluding block** such as **sand** or **gravel** (your eye position must be inside the block).
2. A glitch sound and black-screen warning begin immediately; remaining inside for **2 seconds (40 ticks)** triggers entry.
3. Your Overworld inventory, armor, and offhand are safely **stashed** by the server before you enter.
4. You play through the **Fall Cutscene** and land in **Level 0** with your Backrooms state initialized.

*(Administrators can also trigger entry manually with `/casttothebackrooms <targets>`.)*

---

## 5. Backrooms Survival Rules

- **No Jumping (`JUMP_STRENGTH = 0`):** You cannot jump inside Backrooms dimensions unless you are **touching water** (or in Creative/Spectator mode).
- **Stamina (`0..300`):** Sprinting consumes stamina, shown via the custom HUD bar on the action bar. Running out applies the **tired** state (forces walking and applies a `-20%` walk speed penalty) until stamina recovers above **`200`**.
- **Loot Crates (`wooden_crate`):** Interact with wooden crates to roll supplies from the upstream `crate_loot_table.json` loot table.
- **Flashlight & Wet Zones:** Your flashlight works in Levels 0, 1, 2, and 324. In **The Poolrooms** and **Infinite Field**, trying to toggle it plays the click sound, displays *"Your flashlight got wet. It no longer works"*, and keeps it off.
- **Poolrooms Acid Water:** During Poolrooms **sunset and sunrise** (when `timeOfDay` is `0.25` or `0.75`), water turns acidic and deals `1.0` damage per tick (`theback:acid_water`) to living entities standing in it. Wait until noon/midnight or stay dry.
- **Carpet Cushions Fall Damage:** Landing on Level 0's `carpet_block` negates fall damage.
- **Hidden Nametags:** Player nametags are hidden in the Backrooms to preserve atmosphere.
- **Environmental Events & Entities:** Expect periodic light flickers, blackouts, intercom/music cues, ambience, Level 2 warps, Poolrooms sunsets, Smilers, Walkers, and (when 2+ players are online) SkinWalkers.

---

## 6. Leaving & Untouched Overworld Guarantee

- **In-world Exit:** Progress through the levels (**Level 0 → Level 1 → Level 2 → Poolrooms → Infinite Field**; Level 324 also connects to Poolrooms and Infinite Field). In **Infinite Field**, you must climb above `Y > 57.5` **and be standing on the ground** to trigger the exit back to the **Overworld** unless `stuck_in_the_backrooms` is enabled (in which case you loop back to Level 0).
- **Command Exit:** Run **`/spb leave`** if the server allows exiting (`stuck_in_the_backrooms: false`).
- **Inventory Restoration:** Exiting restores your stashed Overworld main inventory, armor, and offhand completely. If an admin needs to recover a stuck player's stash, they can run `/gimmmiemyinventoryback <targets>`.
- **Untouched Overworld:** Backrooms mechanics, lighting, and shaders stay isolated from normal Overworld play. Default `NoteBlockCarrierGuard` prevents Overworld note blocks from displaying Backrooms carrier textures, and common Overworld blocks (`barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, carpets, concrete, etc.) are never overridden.
