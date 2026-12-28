# Clearframe (Fabric, Minecraft 26.4)

Raises FPS without changing how the game looks. It changes no graphics settings, textures or
effects. It only skips drawing things you cannot see: entities (mobs, items, armor stands...) and block
entities (chests, signs, banners, beds, shulkers...) that are **completely hidden behind full
solid blocks**. Vanilla already skips things outside the screen; Clearframe also skips the
ones hidden behind walls, floors and hills. The benefit is biggest in bases, villages, mob farms and
storage rooms.

## How it stays invisible

- A background thread (not the render thread) casts 9 rays from your eye to each target: one to
  its center and one to each shrunk box corner. A target is hidden only if **every** ray hits a full
  opaque block. Glass, leaves, slabs, fences and other see-through or partial blocks never hide anything.
- It also tests from where your camera will be ~4 ticks ahead, so things are already
  visible before you walk around a corner.
- A target must test hidden **twice in a row** before it is skipped, and it comes back on the first visible test.
- Boxes are padded (entities +0.5, block entities +1 block), so things that are drawn past their box
  (banners, open shulker lids) are not cut off.
- Never culled: players, the ender dragon, your own camera entity, riders/vehicles, glowing or
  name-tagged entities, leashed mobs, very large entities, and "globally rendered" block entities
  (beacon beams, end gateways). If a chunk is not loaded or a read fails, the target counts as visible.
- When the camera and targets are still, only new or moved targets are re-tested (a full pass still
  runs every 250 ms), so the thread uses almost no CPU while you stand still.
- If the **EntityCulling** mod is installed, Clearframe leaves entity culling to it and only does block entities.

## Measured (M1, 8 GB, macOS 15.1, dev client, 2560x1440, vsync off)

Test scene: a stone wall with 651 chests and 150 cows behind it.

| | Culling off | Culling on |
|---|---|---|
| Wall view (everything hidden) | 180.5 fps avg, 1% low 68.1 | **260.5 fps avg, 1% low 85.5** (+44%) |
| Top view (nothing hidden) | 137.8 fps | 129.6 fps (-6%, inside the bench's noise) |
| Screenshot, wall view | | identical, 0 px differ |
| Screenshot, top view | | identical apart from a moving cloud; 0 things culled |

A control run with culling off in every phase still swung ±19%, so differences under ~20%
in one run are noise. A JFR profile puts Clearframe's own render-thread cost at about 1.6% of
samples, roughly 0.1-0.2 ms per frame. On a scene with nothing to hide, expect no gain and a
very small cost.

## Project layout

```
clearframe/
  build.gradle, settings.gradle, gradle.properties, gradlew   Gradle 9.9.4 + Fabric Loom 1.20.2
  src/main/resources/fabric.mod.json, clearframe.mixins.json
  src/main/java/com/kaeden/clearframe/
    ClearframeClient.java    entrypoint, /clearframe command, what may be culled, frame stats
    ClearframeConfig.java    config/clearframe.json
    OcclusionCuller.java     background ray tests (3D DDA through loaded chunk sections)
    Bench.java               /clearframe bench (off,on,on,off,off,on,on,off; 5 s each)
    DevTest.java             self-driving test (only with -Dclearframe.devtest)
    mixin/EntityRenderDispatcherMixin.java       skip hidden entities
    mixin/BlockEntityRenderDispatcherMixin.java  skip hidden block entities
    mixin/EntityRendererInvoker.java             reads an entity's culling box
    mixin/LevelExtractorMixin.java               once-per-frame camera update
```

## Build

Needs JDK 25. Point `JAVA_HOME` at it if it is not your default Java.

```bash
./gradlew build
```

Output: `build/libs/clearframe-1.0.0.jar`.

## Install

1. Fabric Loader 0.20.1+ for Minecraft **26.4** (Fabric installer, or Prism / Modrinth App / CurseForge).
2. Put `clearframe-1.0.0.jar` and **Fabric API** (0.169.x+26.4) in the profile's `mods` folder.
3. With Sodium installed, this has **not been tested**: Sodium has its own entity/block-entity path
   and may bypass these hooks.

## Use

It is on by default; there is nothing to set up.

- `/clearframe` shows status: how many things are hidden right now, how many are tracked, the occlusion pass time and the frame time.
- `/clearframe on` | `off`
- `/clearframe bench`: a 40 s A/B benchmark. Stand still where you want to measure. The result goes to chat and the log (`CF-BENCH`).
  It keeps vanilla's AFK 30 fps cap from kicking in and marks the result INVALID if the game throttles anyway
  (minimized window, menu open). Turn vsync off and set Max Framerate to Unlimited first, or both sides just hit your cap.

Config `config/clearframe.json`: `enabled`, `cullEntities`, `cullBlockEntities`,
`maxDistance` (16-512 blocks; further targets are never tested), `updateIntervalMs` (5-200).

## Test

`./gradlew runClient` starts a dev client with `-Dclearframe.devtest`. It:

1. Creates the world "Cull Test".
2. Builds the wall scene at y=200.
3. Takes screenshots with culling off and on from both views (`run/screenshots/cf_*.png`).
4. Runs the wall benchmark, a control benchmark and the top-view benchmark, logs `CF-TEST` / `CF-BENCH` lines, then quits.

Delete `run/saves/Cull Test` before re-running, or the scene is built a second time.

## Status and alternatives

Early release, tested by its author on one machine (the M1 Mac above). The established mod for this job is
[Entity Culling](https://modrinth.com/mod/entityculling), which is far more widely used and tested.
Clearframe is a small, MIT-licensed take on the same idea with a built-in A/B benchmark. It is not
related to the other Modrinth projects named ClearFrame.

Bug reports are welcome. Please include your Minecraft and mod versions, your mod list, and the output of `/clearframe`.

## License

[MIT](LICENSE). The Gradle wrapper files (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) are Apache-2.0.
Not affiliated with Mojang or Microsoft.
