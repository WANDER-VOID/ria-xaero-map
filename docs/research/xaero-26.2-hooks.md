# Xaero World Map 1.47.2 / Minimap 26.6.2 on Minecraft 26.2 — client-mod hook report

Status: engineering reference for implementing an overlay mod in this workspace.
Scope verified against the exact jars in `libs/`:

| artifact | file | SHA-256 |
|---|---|---|
| Xaero's World Map | `libs/xaeroworldmap-fabric-26.2-1.47.2.jar` | `E2D352426F8CEA6887205A68E4D23A27DA55E4CFB0E98125C7D3C57DC66543FA` |
| Xaero's Minimap | `libs/xaerominimap-fabric-26.2-26.6.2.jar` | `CA40787F59FD0A8F04C17D97B0C89B0B100642F9954B0876AD070EA9051FB05C` |
| XaeroLib | `libs/xaerolib-fabric-26.2-1.8.5.jar` | `9F7331D72C8E0135768638139A9831AE1E38632016916BF04B6F40AC11B92E8E` |

Method names/descriptors below were taken from **bytecode** (`D:\java\bin\javap.exe`, JDK 25.0.2), not only from the
decompiled trees. The decompiled trees in `reference/` are useful for reading logic, but they are **not byte-identical to
the jars** (see §10.1). Where source line numbers and bytecode disagree, bytecode wins.

---

## 0. TL;DR — the decisions that matter

1. **The world-map raster is one big FBO presented as a single deferred GUI blit.** In 1.47.2, `GuiMap.extractRenderState`
   renders tiles, frame, **waypoints/player-tracker markers and the player arrow** into `immediateRenderFBO`, then binds
   the default framebuffer and enqueues one `BlitRenderState` for that FBO. There is therefore **no `GuiGraphicsExtractor`
   hook that can be "above tiles but below Xaero's markers"** — markers are baked into the same texture. The closest
   achievable ordering is "above the whole map raster, below Xaero's screen-space text/buttons" (hooks **W0**/**W1**
   below), or "above tiles/frame, below map elements" only by drawing into the FBO before
   `MapElementRenderHandler.render` (hook **W-1**, fragile).
2. `renderPreDropdown` is a **UI-layer** hook, not a map-layer hook: `ScreenBase.extractRenderState` calls
   `Screen.extractRenderState` (all `renderable` widgets/buttons) *first*, then `renderPreDropdown`, then dropdowns and
   the right-click menu. Drawing there puts you **above Xaero's buttons**, which is why it works for SIMMC's toolbar but
   is wrong for content that must sit under Xaero's UI.
3. `GuiRenderUtil` has **moved**: it is `xaero.lib.client.render.util.GuiRenderUtil`, not
   `xaero.map.render.util.GuiRenderUtil`. The latter does not exist in 1.47.2 (SIMMC's import is from 1.39.x).
4. The GUI is **record-only** in 26.2: `GuiGraphicsExtractor` enqueues `BlitRenderState`s into `GuiRenderState`;
   `GuiRenderer.render()` executes them later. `GuiRenderUtil.flushGUI()` is exactly `GuiRenderer.render()` and resets
   the queue — it is the only supported way to interleave legacy immediate-mode drawing with the deferred queue.
5. The world-map scale used for screen mapping is **`GuiMap.scale / GuiMap.screenScale`** (GUI px per map block).
   SIMMC's `mapScale = scale / screenScale` is correct; its `screenX = width/2 + (worldX - cameraX) * mapScale` is only
   correct when the dimension's coordinate divisor is 1.
6. On the minimap, SIMMC's target (`INVOKE …;renderOutsidePip`, **before**) is **after** the whole minimap including
   frame/icons/waypoints, not before them — in 26.2 the minimap is rendered into a PIP texture by
   `MinimapProcessor.onRender → MinimapRenderer.renderMinimap`, and `renderOutsidePip` only draws info displays. It is
   still a good "above the minimap" hook; being *under* the frame requires hooking inside `renderMinimap` after
   `renderChunks`.
7. Xaero class names are stable; **methods and fields are not**. Concrete proof: SIMMC's GUI anchor
   `Lxaero/map/settings/ModSettings;renderArrow:Z` does not exist in 1.47.2 (`xaero.map.settings.ModSettings` now has
   only `regionCacheHashCode`). Use `INVOKE` anchors on long-lived methods and fail soft.

---

## 1. `GuiMap` render pipeline in 26.2

### 1.1 Signature and locals

`xaero/map/gui/GuiMap.java:814` (decompiled):

```java
public void extractRenderState(GuiGraphicsExtractor guiGraphics, int scaledMouseX, int scaledMouseY, float delta)
```

Bytecode descriptor (from `javap -p -s`):

```
extractRenderState:(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V
```

`GuiMap` fields confirmed present in 1.47.2 (`javap -p`):

```
private double screenScale;          // = Window.getGuiScale() (int widened)
private double cameraX, cameraZ;     // map-block coords (world / playerDimDiv)
private double scale;                // userScale * scaleMultiplier, physical px per block
private double userScale;            // animated zoom
private static double destScale;     // zoom target, default 3.0
private HoveredMapElementHolder<?,?> viewed;
private HoveredMapElementHolder<?,?> viewedOnMousePress;
private boolean viewedInList;
private MapMouseButtonPress leftMouseButton, rightMouseButton;
private MapProcessor mapProcessor;
private GuiRightClickMenu rightClickMenu;
public static boolean hiddenUI;
private Button settingsButton, waypointsButton, playersButton, ... zoomInButton, zoomOutButton;
```

Note: `screenScale`, `scale`, `cameraX/Z` are **private**; `getUserScale()` is public but there is no public getter for
`scale` or `screenScale` (`javap` shows `public double getUserScale()` only).

### 1.2 What the method actually does (bytecode offsets in `extractRenderState`)

| bc offset | action | decompiled line |
|---|---|---|
| `1241`–`1297` | create `BlitRenderState(XaeroRenderType.RP_MAP_FRAME, immediateRenderFBO.getColorTextureView(), pose*scale(1/screenScale), 0,0,W,H, 0,1,1,0, -1, null)` | 946–968 |
| `1300` | `GuiRenderState.addGuiElement(blitState)` — **the world map is submitted here, but executed later** | 968 |
| `3656` | `primaryScaleFBO.bindAsMainTarget(false)` — tile pass starts | 1232 |
| `6389`, `6400` | `rendererProvider.draw(withLightRenderer)` / `draw(noLightRenderer)` — tiles flushed into `primaryScaleFBO` | 1613–1615 |
| `7121` | `immediateRenderFBO.bindAsMainTarget(false)` — composite/frame pass starts | 1757 |
| `7300`–`7403` | `MAP_FRAME` renderer, `renderTexturedModalRect(...)` primaryScaleFBO → immediateRenderFBO | 1776–1795 |
| `7410` | `MultiTextureRenderTypeRendererProvider.draw(mainFrameRenderer)` — **map surface complete** | 1795 |
| `7418`–`7431` | `matrixStack.scale(scale, scale, 1)` — map-block-space for markers | 1797 |
| `7447`–`7514` | `WorldMap.mapElementRenderHandler.render(...)` — waypoints, player-tracker markers, hover highlight | 1802–1825 |
| `7546`–`…` | footprints, player arrow / far-arrow (still in immediateRenderFBO) | 1831–1966 |
| `8483` | `immediateRenderFBO.bindDefaultFramebuffer(mc)` — **map raster finished, GUI pass starts** | 1971 |
| `9907` | `invokespecial ScreenBase.extractRenderState(...)` — widgets/buttons, then `renderPreDropdown`, then dropdowns | 2200 |
| `9926` | `rightClickMenu.extractRenderState(...)` | 2204 |
| after | tooltips, `MessageBoxRenderer` | 2207–2236 |

Key structural facts:

* The composed map (tiles, frame, markers, arrows) ends up in **`immediateRenderFBO`**; tiles are drawn into
  `primaryScaleFBO` first and composited into `immediateRenderFBO` at offsets 7300–7403. It becomes visible only because
  the `BlitRenderState` created at offset 1241 samples `immediateRenderFBO.getColorTextureView()` when the GUI queue is
  executed later in the frame.
* The pose used for the FBO pass is the shared `WorldMap.worldMapClientOnly.getMapScreenPoseStack()`:
  `scale(1/screenScale)` then `translate(windowWidth/2, windowHeight/2)` (lines 1234–1235), then `scale(fboScale,-fboScale)`
  (1271) for tiles, then, for markers, `scale(scale)` (1797). Net mapping for anything drawn in the marker pass:
  **1 map block = `scale / screenScale` GUI pixels, origin at screen centre**.
* The extractor's own `pose()` is only used for the map blit: `pushMatrix(); scale(1/screenScale); …; popMatrix()`
  (lines 946–969). By the time control reaches `bindDefaultFramebuffer` (offset 8483) the extractor pose is identity.
* `hiddenUI` (`public static boolean`) suppresses widget rendering (`super.extractRenderState` at 9907 is guarded by
  `!hiddenUI`), but the map raster itself is still rendered.

### 1.3 Injection points and exact `@At` targets

There are four meaningful strata/positions. (D = descriptor.)

#### W-1 — inside the map FBO, above tiles/frame, below map elements (markers/arrow)

This is the **only** way to be under Xaero's waypoint/player markers. It does **not** use `GuiGraphicsExtractor`; you draw
immediate-mode into the currently bound `immediateRenderFBO`, with the marker-pass pose.

```java
@Inject(
    method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
    at = @At(
        value = "INVOKE",
        target = "Lxaero/map/element/MapElementRenderHandler;render(" +
                 "Lxaero/map/gui/GuiMap;" +
                 "Lxaero/lib/client/graphics/XaeroBufferProvider;" +
                 "Lxaero/map/graphics/renderer/multitexture/MultiTextureRenderTypeRendererProvider;" +
                 "DDIIDDDDDFZ" +
                 "Lxaero/map/element/HoveredMapElementHolder;" +
                 "Lnet/minecraft/client/Minecraft;F" +
                 ")Lxaero/map/element/HoveredMapElementHolder;",
        shift = At.Shift.BEFORE),
    remap = false)
private void ria$drawUnderMapElements(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
    // current target: immediateRenderFBO (bound at 1757)
    // current pose  : translate(centre) * scale(1/screenScale) * scale(scale)
}
```

Equivalent shorter anchor (the last `MAP_FRAME` flush; there are three `draw(...)` calls in this method, this is ordinal 2):

```java
@At(value = "INVOKE",
     target = "Lxaero/map/graphics/renderer/multitexture/MultiTextureRenderTypeRendererProvider;draw(" +
              "Lxaero/map/graphics/renderer/multitexture/MultiTextureRenderTypeRenderer;)V",
     ordinal = 2, shift = At.Shift.AFTER)
```

…but prefer the `MapElementRenderHandler.render` INVOKE: the ordinal is sensitive to any new flush Xaero adds.

Drawing in W-1 (sketch; see §2.2 for why `RP_POSITION_TEX_ALPHA`):

```java
PoseStack pose = WorldMap.worldMapClientOnly.getMapScreenPoseStack(); // same object as local `matrixStack`
pose.pushPose();
pose.translate((float)(worldX / dimDiv - cameraX), (float)(worldZ / dimDiv - cameraZ), 0.0F);

AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(MAP_TEXTURE_ID);
ImmediateRenderUtil.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
ImmediateRenderUtil.texturedRect(
        pose, 0.0F, 0.0F, u1, v1, w, h, u2, v2, 256.0F,
        XaeroRenderType.RP_POSITION_TEX_ALPHA,
        new PreparedRenderType.Texture("Sampler0", tex.getTextureView(), tex.getSampler()));
pose.popPose();
```

Caveats (real, not theoretical):

* The immediate buffer is flushed by `ImmediateRenderUtil` itself; do **not** call `GuiRenderUtil.flushGUI()` here — the
  GUI render target is not the map FBO and the map blit has not happened yet.
* This runs inside Xaero's ortho projection (`Misc.minecraftOrtho` at line 929) with model-view translated `-11000`.
* `MapElementRenderHandler.render` has a 17-argument descriptor that has changed before (cave/mouse/brightness args were
  added over versions). Treat W-1 as version-fragile and gate it with `require = 0` + a runtime capability check.

#### W0 — GUI pass, immediately after the map raster, below all Xaero screen-space UI (recommended)

Target the transition out of the FBO pass:

```java
@Inject(
    method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
    at = @At(
        value = "INVOKE",
        target = "Lxaero/map/graphics/ImprovedFramebuffer;bindDefaultFramebuffer(Lnet/minecraft/client/Minecraft;)V",
        shift = At.Shift.AFTER),
    remap = false)
private void ria$overlayAboveMapRaster(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) { ... }
```

* Unique `bindDefaultFramebuffer` INVOKE inside `extractRenderState` (offset 8483) → no `ordinal` needed.
* At this point `cameraX`, `cameraZ`, `scale`, `screenScale` are final for the frame (computed at lines 990–1069) and the
  extractor pose is identity, so `guiGraphics.blit(...)`/`fill(...)` use ordinary GUI coordinates.
* Everything Xaero enqueues **after** this point (coordinate readout, zoom text, biome/status lines, waypoint/player
  menus, map-switch text, top-right icon, then widgets/buttons in `super`) is added later to the same `GuiRenderState`
  stratum and therefore draws **above** your overlay when bounds intersect.
* The map raster you are above already contains waypoints, tracked players and the player arrow (they were baked before
  8483). This is the closest match to "above map tiles, below Xaero's UI/buttons/markers" that exists: markers cannot be
  separated from the raster.
* Runs even when `GuiMap.hiddenUI == true` (guard yourself if you want to hide with the UI).

#### W1 — just before `super.extractRenderState` (above map text, below widgets/buttons)

```java
@Inject(
    method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
    at = @At(
        value = "INVOKE",
        target = "Lxaero/lib/client/gui/ScreenBase;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        shift = At.Shift.BEFORE),
    remap = false)
private void ria$overlayBelowWidgets(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) { ... }
```

* Bytecode offset 9907; owner is literally `xaero/lib/client/gui/ScreenBase` (constant `#2302`), so this is a stable
  anchor as long as `GuiMap` keeps extending `ScreenBase`.
* Lands **above** the coordinate/zoom/biome text, `mapSwitchingGui.renderText`, the top-right map icon (`width-34,2`),
  the waypoint/player list menus and the PAC overlay; **below** `Screen.extractRenderState`'s renderables (Xaero's
  buttons + your own widgets) and below `renderPreDropdown`, dropdowns, right-click menu and tooltips.
* Use this if the overlay must cover Xaero's map text; use W0 if it must not.

#### W2 — `renderPreDropdown` (UI-only layer, above buttons)

```java
@Inject(method = "renderPreDropdown(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        at = @At("HEAD"), remap = false)
private void ria$uiPass(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) { ... }
```

### 1.4 Is `renderPreDropdown` a viable UI overlay hook?

**Yes for UI, no for map content.** Verified call order from `ScreenBase.extractRenderState` bytecode
(`xaerolib-fabric-26.2-1.8.5.jar`, `javap -c`):

```
0  this.handleRefresh()
4  invokespecial Screen.extractRenderState(GuiGraphicsExtractor,IIF)   // renderables = buttons/widgets
19 invokevirtual renderPreDropdown(GuiGraphicsExtractor,IIF)            // your hook
23.. DropDownWidget loop
79  openDropdown.render(...)
```

and `Screen.extractRenderState` (26.2) is only:

```java
for (Renderable r : this.renderables) r.extractRenderState(guiGraphics, mouseX, mouseY, delta);
```

Consequences:

* `renderPreDropdown` is called **after** every `addRenderableWidget` button has been enqueued, so anything drawn there
  is above Xaero's settings/zoom/waypoint buttons (and above your own widgets too).
* It is called **before** dropdowns and before `GuiMap`'s right-click menu (which is rendered at 2204, outside
  `super.extractRenderState`), so dropdowns/context menus stay on top. Good.
* It is only reached when `!GuiMap.hiddenUI` (the `super` call at 9907 is guarded) and only if the map's
  `extractRenderState` reaches its tail (it always does unless `primaryScaleFBO` is broken and the method returns early
  at line 1229).
* Because `GuiRenderState.addGuiElement` inserts a new element **above the highest intersecting existing element**,
  drawing a full-width toolbar in `renderPreDropdown` places it above the overlapping Xaero buttons; that is exactly the
  behaviour SIMMC relies on.

**Verdict:** use W2 for a toolbar/panel that is conceptually part of the UI; use W0 for map-anchored content.

### 1.5 The 26.2 "extractor" model — constraints you must design around

`GuiGraphicsExtractor` (`javap -p`, client jar):

```java
private final Minecraft minecraft;
private final Matrix3x2fStack pose;
private final GuiGraphicsExtractor$ScissorStack scissorStack;
private final GuiRenderState guiRenderState;
public Matrix3x2fStack pose();
public void nextStratum();
public void blurBeforeThisStratum();
public void enableScissor(int x0, int y0, int x1, int y1);
public void disableScissor();
public boolean containsPointInScissor(int x, int y);
public int guiWidth(); public int guiHeight();
```

Constraints, verified in bytecode:

1. **Everything is recorded, nothing is drawn.** `innerBlit(…)` does:
   `guiRenderState.addGuiElement(new BlitRenderState(pipeline, TextureSetup.singleTexture(view,sampler), new Matrix3x2f(pose), x0,x1,y0,y1,u0,u1,v0,v1,color, scissorStack.peek()))`.
   The pose is **snapshotted** — mutating the stack afterwards does not move an already-issued blit.
   `GuiRenderer.render()` executes the queue later (after all screen extraction). Reading pixels or expecting immediate
   visibility is not possible.
2. **Coordinates are GUI-scaled**, not physical pixels: `guiWidth() == Window.getGuiScaledWidth()`. Multiply by
   `Window.getGuiScale()` for framebuffer pixels.
3. **Scissor is a stack of transformed rectangles.** `enableScissor(x0,y0,x1,y1)` builds
   `new ScreenRectangle(x0,y0,x1-x0,y1-y0)`, transforms it by the current pose (`transformAxisAligned`), pushes it; the
   current top is captured into each `BlitRenderState`. `disableScissor()` pops. `enableScissor` arguments are **corners
   (x0,y0,x1,y1)**, not width/height.
4. **Strata.** `nextStratum()` appends a new top-level `GuiRenderState.Node` (parent `null`); the GUI renderer walks the
   strata list in order, so a later stratum draws above every earlier stratum regardless of bounds. Inside one stratum,
   `addGuiElement` calls `findAppropriateNode` / `navigateToAboveHighestElementWithIntersectingBounds`: the new element is
   inserted above the highest existing element (element/item/text/PIP lists) whose bounds intersect it;
   `lastElementBounds.encompasses(newBounds)` short-circuits to `up()`.
   * `Screen.extractRenderStateWithTooltipAndSubtitles` (the outer wrapper) does:
     `nextStratum(); extractBackground(); nextStratum(); extractRenderState(); extractDeferredElements();`
     so a screen's whole `extractRenderState` — map blit, map text, widgets, `renderPreDropdown` — normally lives in **one
     stratum**, ordered by insertion/bounds. Tooltips are extracted after and therefore sit on top.
5. **Textures are resolved at submit time** for the `Identifier` overloads:
   `innerBlit(pipeline, Identifier, …)` → `Minecraft.getTextureManager().getTexture(location)` →
   `AbstractTexture.getTextureView()/getSampler()`. If the texture has never been uploaded, `getTextureView()` throws
   `IllegalStateException("Texture view does not exist, …")`.
6. **`flushGUI()` is the escape hatch** (see §2.4). Calling it mid-extraction executes and clears the queue, so the map
   blit and everything before it hit the framebuffer immediately; anything enqueued afterwards goes into a fresh queue.
   Don't call it from inside the FBO pass.

---

## 2. Drawing textured quads/tiles in 26.2

### 2.1 Exact `blit(…)` overloads (parameter names from `MethodParameters`)

From `javap -v net.minecraft.client.gui.GuiGraphicsExtractor`:

```java
// (a) dest w/h, source origin u/v, full texture size, tint
public void blit(RenderPipeline renderPipeline, Identifier texture,
                 int x, int y, float u, float v,
                 int width, int height, int textureWidth, int textureHeight, int color);

// (b) same without tint (color = -1)
public void blit(RenderPipeline renderPipeline, Identifier texture,
                 int x, int y, float u, float v,
                 int width, int height, int textureWidth, int textureHeight);

// (c) dest w/h + explicit source region w/h  ← the tiled-map overload
public void blit(RenderPipeline renderPipeline, Identifier texture,
                 int x, int y, float u, float v,
                 int width, int height,
                 int srcWidth, int srcHeight,
                 int textureWidth, int textureHeight);

// (d) (c) + tint
public void blit(RenderPipeline renderPipeline, Identifier texture,
                 int x, int y, float u, float v,
                 int width, int height,
                 int srcWidth, int srcHeight,
                 int textureWidth, int textureHeight, int color);

// (e) absolute rect + normalized uv, implicit RenderPipelines.GUI_TEXTURED
public void blit(Identifier texture,
                 int x0, int y0, int x1, int y1,
                 float u0, float v0, float u1, float v1);

// (f) same but raw GpuTextureView + GpuSampler (no TextureManager lookup)
public void blit(GpuTextureView textureView, GpuSampler sampler,
                 int x0, int y0, int x1, int y1,
                 float u0, float v0, float u1, float v1);
```

Verified semantics of (d) from bytecode: it computes
`x1 = x+width, y1 = y+height, u0 = u/textureWidth, u1 = (u+srcWidth)/textureWidth,
v0 = v/textureHeight, v1 = (v+srcHeight)/textureHeight` and calls
`innerBlit(pipeline, texture, x0, x1, y0, y1, u0, u1, v0, v1, color)`.
(Note the unusual internal argument order `x0,x1,y0,y1`; irrelevant for callers.)

For tiled world-map images use **(c)**: `width/height` is the destination size, `srcWidth/srcHeight` the source region,
`textureWidth/textureHeight` the full texture dimensions (e.g. 256×256). Because it is integer-based, draw one call per
tile at exact GUI coordinates; do not try to "tile" a single blit — `innerTiledBlit`/`TiledBlitRenderState` is private and
only reachable through `blitSprite` for atlas sprites.

Example — 4×4 tiles of a 1024×1024 dynamic map image, drawn at `(originX, originY)` in GUI space:

```java
final int TEX = 1024, TILE = 256;
int dx = originX, dy = originY;
for (int ty = 0; ty < 4; ty++) {
    for (int tx = 0; tx < 4; tx++) {
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, MAP_TEXTURE_ID,
                         dx + tx * TILE, dy + ty * TILE,      // dest x,y
                         tx * TILE,     ty * TILE,            // source u,v (texels)
                         TILE, TILE,                          // dest size
                         TILE, TILE,                          // source region
                         TEX, TEX);                           // full texture size
    }
}
```

To draw in map space, transform the pose instead of every coordinate:

```java
guiGraphics.pose().pushMatrix();
guiGraphics.pose().translate(screenCentreX, screenCentreY);
guiGraphics.pose().scale((float) mapScale);          // scale / screenScale
guiGraphics.pose().translate((float) -cameraX, (float) -cameraZ); // map-block coords now map to screen
blitTile(guiGraphics, /*map block x*/ 0, /*map block z*/ 0, ...);
guiGraphics.pose().popMatrix();
```

Because `BlitRenderState` snapshots the pose, the above works; each emitted state stores the composite matrix.

### 2.2 Render pipeline constant

`javap -p net.minecraft.client.renderer.RenderPipelines` shows (among many) `GUI`, `GUI_INVERT`, `GUI_TEXT`,
`GUI_TEXTURED`, `GUI_TEXTURED_PREMULTIPLIED_ALPHA`, `GUI_OPAQUE_TEXTURED_BACKGROUND`, `GUI_NAUSEA_OVERLAY`,
`ENTITY_OUTLINE_BLIT`, `TRACY_BLIT`, `ANIMATE_SPRITE_BLIT`.

* **Use `RenderPipelines.GUI_TEXTURED`** for GUI-space textured quads with alpha blending. Xaero uses it for its own
  icons/buttons (`GuiMap.java:2195`, `WaypointMapRenderer.java:238-239`,
  `EditorListEntryWithIcon.java:86`).
* Use `RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA` only for premultiplied-alpha sources (vanilla uses it when
  compositing PIP textures / item atlas).
* `RenderPipelines.GUI` for untextured `fill`.
* For immediate-mode drawing **inside the world-map FBO** (W-1), use Xaero's own pipelines:
  `XaeroRenderType.RP_POSITION_TEX_ALPHA` / `RP_POSITION_TEX_ALPHA_PRE` (chosen by
  `ImmediateRenderUtil.texturedRect`), or `XaeroRenderType.RP_MAP_FRAME` (what Xaero's final map blit uses,
  `GuiMap.java:954`). Do **not** use `GUI_TEXTURED` there unless you have verified the projection/blend; GUI pipelines
  expect the GUI render pass.

### 2.3 Texture setup requirements

`blit(pipeline, Identifier, …)` resolves through `TextureManager` at call time. Requirements:

1. The `Identifier` must have been **registered** (and uploaded) with `Minecraft.getInstance().getTextureManager()`.
   `TextureManager.getTexture(id)` lazily creates a `SimpleTexture` and calls `registerAndLoad` if missing, which will
   produce a missing-texture (and a log warning) — register your dynamic texture first.
2. `textureWidth/textureHeight` must be the real texture dimensions; `u/v` and `srcWidth/srcHeight` are in texels of that
   texture. No power-of-two restriction.
3. The sampler is the one on the `AbstractTexture` (`getSampler()`). `DynamicTexture` uses
   `SamplerCache.getRepeat(FilterMode.NEAREST)` (from `AbstractTexture.<init>` and `DynamicTexture.createTexture`), i.e.
   **repeat address mode + nearest filtering**. If you want clamp-to-edge or linear filtering, build your own sampler with
   `RenderSystem.getSamplerCache()` and use overload (f)/(§2.1) with `tex.getTextureView()`.
4. No mipmaps: `DynamicTexture.createTexture` calls `GpuDevice.createTexture(..., mipLevels = 1, ...)`. Minified tiles
   will shimmer; generate mipmaps manually only if you create the `GpuTexture` yourself
   (`TextureUtils.generateMipmaps(view)` exists in XaeroLib).
5. Blending: `GUI_TEXTURED` is the standard alpha-blend GUI pipeline; pass `color = -1` for no tint or an ARGB color via
   the `color` overloads.

### 2.4 Flush / deferred ordering, and the `GuiRenderUtil` equivalent

* The class is **`xaero.lib.client.render.util.GuiRenderUtil`** in XaeroLib 1.8.5. `xaero.map.render.util.GuiRenderUtil`
  **does not exist** in 1.47.2 (`jar tf` of the world-map jar has no `GuiRenderUtil`; XaeroLib has
  `xaero/lib/client/render/util/GuiRenderUtil.class`). SIMMC's import is a 1.39.x artefact.
* `GuiRenderUtil` API (javap):

  ```java
  public static void flushGUI();
  public static void submitBlit(GuiGraphicsExtractor g, RenderPipeline pipeline,
                                GpuTextureView view, GpuSampler sampler,
                                int x0,int y0,int x1,int y1,
                                float u0,float v0,float u1,float v1,int color);
  ```

  `flushGUI()` bytecode is exactly:
  `((IGameRenderer) Minecraft.getInstance().gameRenderer).xaero_lib_getGuiRenderer().render();`
  i.e. it runs `GuiRenderer.render()` — prepare/upload/draw — and `GuiRenderer.render()` ends with
  `renderState.reset()` (verified bytecode: `StagedVertexBuffer.endFrame()`, `draws.clear()`,
  `GuiRenderState.reset()`). So after `flushGUI()` the deferred queue is empty and later extractor calls start a new
  queue that will be drawn at the normal end-of-frame flush.
* `submitBlit` reflectively invokes the private `GuiGraphicsExtractor.innerBlit(RenderPipeline, GpuTextureView,
  GpuSampler, IIIIFFFFI)` — useful to submit a raw texture view without registering it in `TextureManager` (this is
  exactly what it is for).
* When is `flushGUI` needed? Only when you interleave **immediate** GPU drawing (Xaero's `ImmediateRenderUtil`,
  `GuiGraphicsUtils.blit`, raw `RenderSystem` passes) with the deferred queue. It is *not* needed for
  `guiGraphics.blit(...)`. Xaero itself calls it in `ConfirmScreenBase.renderEscapeScreen`
  (`ConfirmScreenBase.java:61`) and SIMMC calls it after its world-map surface pass.
* Do **not** call `flushGUI()` inside W-1 (the map render target is `immediateRenderFBO`, not the screen).

### 2.5 `pose()` and camera translation — is Xaero already in screen space?

* `GuiGraphicsExtractor.pose()` returns `org.joml.Matrix3x2fStack` (2-D affine). Standard operations:
  `pushMatrix()`, `popMatrix()`, `translate(float,float)`, `scale(float,float)`, `rotate(float)`, `mul(Matrix3x2fc)`.
  There is no 3-D `PoseStack` in the extractor.
* Xaero does **not** apply camera translation through the extractor. It applies it inside the FBO:
  `translate(screen centre) * scale(1/screenScale) * scale(scale)` and draws tiles at `(textureX - flooredCameraX)` in
  map-block units (`GuiMap.java:1234-1272, 1489-1526, 1797`). The final image is submitted as **one full-screen
  screen-space blit**. So:
  * From the extractor's point of view, the map **is** already in screen space — a `blit` at `(0,0)` with the map's
    `width/height` covers it, and no camera transform is needed for plain overlays.
  * A **map-anchored** overlay (icons at world coordinates) must apply camera/zoom itself:
    `screenX = width/2 + (worldX/dimDiv - cameraX) * (scale/screenScale)`,
    `screenY = height/2 + (worldZ/dimDiv - cameraZ) * (scale/screenScale)`.
    See §5.4 for the derivation and SIMMC comparison.

---

## 3. Runtime dynamic textures in 26.2

### 3.1 Classes (javap, client jar)

```java
public class TextureManager {
    public void registerAndLoad(Identifier, ReloadableTexture);
    public void register(Identifier, AbstractTexture);       // simply byPath.put + safeClose(old)
    public AbstractTexture getTexture(Identifier);           // lazily new SimpleTexture + registerAndLoad
    public void release(Identifier);                         // byPath.remove + close texture
}

public abstract class AbstractTexture implements AutoCloseable {
    protected GpuTexture texture; protected GpuTextureView textureView; protected GpuSampler sampler;
    public GpuTexture getTexture();            // throws if null
    public GpuTextureView getTextureView();    // throws IllegalStateException if null
    public GpuSampler getSampler();
    public void close();                       // releaseTextures(): texture.close(), textureView.close()
}

public class DynamicTexture extends AbstractTexture implements Dumpable {
    public DynamicTexture(Supplier<String> label, NativeImage pixels); // creates texture + uploads
    public DynamicTexture(String label, int w, int h, boolean useCalloc); // creates texture, NO upload
    public DynamicTexture(Supplier<String> label, int w, int h, boolean useCalloc);
    public void upload();                       // CommandEncoder.writeToTexture(texture, pixels)
    public NativeImage getPixels();
    public void setPixels(NativeImage);        // closes old pixels, replaces reference (no upload)
    public void close();                       // pixels.close() + AbstractTexture.close()
}

public final class NativeImage implements AutoCloseable {
    public NativeImage(int w, int h, boolean useCalloc);
    public static NativeImage read(InputStream) / read(byte[]) / read(ByteBuffer);
    public void setPixelABGR(int x, int y, int abgr);
    public int getWidth(); public int getHeight();
    public void close();
}
```

`Minecraft.getTextureManager()` exists (`javap -p net.minecraft.client.Minecraft`), as does
`Minecraft.execute(Runnable)` / `submit(Supplier)` inherited from `ReentrantBlockableEventLoop`.

### 3.2 Registering a decoded image (exact calls)

```java
public static final Identifier MAP_TEXTURE_ID =
        Identifier.fromNamespaceAndPath("ria_xaero_map", "dynamic/world_overlay");

/** Call on the client/render thread, e.g. from the client tick or from a worker via mc.execute(). */
public static DynamicTexture install(NativeImage image) {
    Minecraft mc = Minecraft.getInstance();
    DynamicTexture tex = new DynamicTexture(() -> "ria_xaero_map overlay", image); // creates + uploads
    mc.getTextureManager().register(MAP_TEXTURE_ID, tex);                          // replaces + closes any old one
    return tex;
}
```

* `new DynamicTexture(Supplier<String>, NativeImage)` creates the GPU texture (`RGBA8_UNORM`, 1 mip level),
  a texture view, a repeat/nearest sampler, and immediately calls `upload()`.
* Ownership of the `NativeImage` transfers to the `DynamicTexture`; do **not** close it yourself while the texture lives.
  `DynamicTexture.close()` / `setPixels()` close it.
* Decoding: `NativeImage.read(byte[])` (STB) is the simplest path. PNG via `ImageIO` → `BufferedImage` needs a manual copy
  because `NativeImage` stores ABGR ints:

  ```java
  BufferedImage src = ImageIO.read(new ByteArrayInputStream(pngBytes));
  NativeImage img = new NativeImage(src.getWidth(), src.getHeight(), false);
  for (int y = 0; y < src.getHeight(); y++) {
      for (int x = 0; x < src.getWidth(); x++) {
          int argb = src.getRGB(x, y);                 // AARRGGBB
          int abgr = (argb & 0xFF00FF00)               // keep A and G
                   | ((argb & 0x000000FF) << 16)       // B -> bits 16..23
                   | ((argb >>> 16) & 0x000000FF);     // R -> bits 0..7
          img.setPixelABGR(x, y, abgr);                // NativeImage wants AABBGGRR
      }
  }
  ```

  (If your source is already PNG/JPEG bytes, prefer `NativeImage.read`, which handles the format directly and avoids the
  conversion bug surface.)
* For a texture you will update every frame, prefer the `DynamicTexture(label, w, h, false)` constructor (allocates, no
  upload) and call `upload()` after filling `getPixels()` — one GPU allocation, many writes:

  ```java
  DynamicTexture tex = new DynamicTexture(() -> "ria tile atlas", 1024, 1024, false);
  mc.getTextureManager().register(MAP_TEXTURE_ID, tex);
  // later, same thread:
  NativeImage px = tex.getPixels();
  px.fillRect(0, 0, 1024, 1024, 0);
  // ... write pixels ...
  tex.upload();
  ```

### 3.3 Updating and releasing

```java
// same thread as render:
tex.setPixels(newImage); // closes old NativeImage, does NOT upload
tex.upload();            // writes newImage to the existing GpuTexture

// full teardown:
Minecraft.getInstance().getTextureManager().release(MAP_TEXTURE_ID); // removes + closes GPU texture/view
```

* `setPixels` does not resize; the new image must have the same dimensions as the existing `GpuTexture`. To change size,
  create a new `DynamicTexture` and `register` it under the same `Identifier` (register closes the old one).
* `TextureManager.release` → `safeClose` → `AbstractTexture.close()` → `GpuTexture.close()` + `GpuTextureView.close()`.
  After that, `getTextureView()` throws; remove all references before releasing.
* Releasing from a `Screen.removed()` is fine; releasing from a world unload is fine. Do not release while a
  `BlitRenderState` referencing the view may still be queued for this frame (in practice: release at tick boundaries, not
  between submit and flush).

### 3.4 Thread affinity

* `DynamicTexture` construction, `upload()`, `setPixels()` and `TextureManager.register/release/getTexture` all touch
  `RenderSystem.getDevice()` / `GpuDevice` and a plain `HashMap`. **They must run on the client (render) thread.**
* `RenderSystem.isOnRenderThread()` / `assertOnRenderThread()` exist if you want a guard.
* `NativeImage.read(...)` and pixel manipulation are CPU/native-memory only and *can* run on a worker thread, but the
  `NativeImage` must then be handed to the render thread before being given to a `DynamicTexture` (no concurrent access).
  Canonical pattern:

  ```java
  CompletableFuture.supplyAsync(() -> decodeTile(url), IO_POOL)          // NativeImage on worker
      .thenAccept(img -> Minecraft.getInstance().execute(() -> {        // hop to render thread
          DynamicTexture t = new DynamicTexture(() -> "tile", img);
          Minecraft.getInstance().getTextureManager().register(id, t);
      }));
  ```

---

## 4. Minimap hooks (26.6.2)

### 4.1 Call chain and the PIP (picture-in-picture) model

1. `xaero.hud.render.HudRenderer.render(...)` iterates modules, computes `ModuleRenderContext` (screen size, GUI scale,
   x/y/w/h) and calls `xaero.hud.minimap.module.MinimapRenderer.render(session, c, guiGraphics, partialTicks)`
   (`HudRenderer.java:20-62`).
2. `xaero.hud.minimap.module.MinimapRenderer.render` (`MinimapRenderer.java:21-76`):
   * builds/updates a `MinimapPipRenderState` with `renderX/renderY/c.screenWidth/c.screenHeight/c.screenScale/
     minimapScale/session.getConfiguredWidth()/c.w/partialTicks`
   * **enqueues it**: `((IGuiGraphics) guiGraphics).xaero_mm_getGuiRenderState().addPicturesInPictureState(renderState);`
     (line 59)
   * then calls `session.getProcessor().getRenderer().renderOutsidePip(session, renderX, renderY, c.screenWidth,
     c.screenHeight, c.screenScale, minimapScale, session.getConfiguredWidth(), partialTicks, guiGraphics)` (lines 60-73).
3. The PIP state is executed later by `GuiRenderer.prepare()` → `PictureInPictureRenderer.prepare()` →
   `MinimapPipRenderer.renderToTexture()` → `MinimapProcessor.onRender(...)` →
   `xaero.common.minimap.render.MinimapRenderer.renderMinimap(...)`.
   `PictureInPictureRenderer.prepare` sets `RenderSystem.outputColorTextureOverride/outputDepthTextureOverride` to the
   PIP texture, so everything `renderMinimap` draws lands in the PIP texture, which vanilla then composites with
   `GUI_TEXTURED_PREMULTIPLIED_ALPHA`.
4. `renderMinimap` order (bytecode-verified, `xaero.common.minimap.render.MinimapRenderer`):
   `renderChunks(...)` at bc `528` → frame (`drawMyTexturedModalRect` / `drawTexturedElipseInsideRectangle*`) → compass
   (optional) → `minimap.getOverMapRendererHandler().prepareRender/render` (waypoints + radar icons) → compass (optional)
   → crosshair → main-entity arrow.
5. `renderOutsidePip` (bc `1682`) only draws **info displays** (coords/biome/etc.) in the GUI pass:
   `guiGraphics.pose().pushMatrix(); scale(1/mapScale); minimap.getInfoDisplays().getRenderer().render(...); popMatrix()`.

Therefore:

* **SIMMC's inject** `INVOKE Lxaero/common/minimap/render/MinimapRenderer;renderOutsidePip` (before) runs **after** the
  PIP state was enqueued and after `renderMinimap` will have drawn frame/icons/waypoints into it. Its overlay is above the
  **whole** minimap (frame included), not between pixels and frame.
* The only true "after map pixels, before frame/icons/waypoints" position is **inside `renderMinimap`, immediately after
  `renderChunks(...)` returns**.
* Because the PIP texture is composited as a unit, anything you draw in `renderMinimap` is clipped/moved with the minimap
  automatically; anything you draw in `renderOutsidePip`/`render` is in normal GUI space and must be clipped to the circle
  yourself if needed.

### 4.2 Hook A — above the whole minimap, before info displays (SIMMC-style; recommended for a HUD overlay)

```java
@Mixin(value = xaero.hud.minimap.module.MinimapRenderer.class, remap = false)
public abstract class MinimapOverlayMixin {

    @Inject(
        method = "render(Lxaero/hud/minimap/module/MinimapSession;" +
                 "Lxaero/hud/render/module/ModuleRenderContext;" +
                 "Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V",
        at = @At(
            value = "INVOKE",
            target = "Lxaero/common/minimap/render/MinimapRenderer;renderOutsidePip(" +
                     "Lxaero/hud/minimap/module/MinimapSession;IIIIDFIF" +
                     "Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            shift = At.Shift.BEFORE),
        remap = false)
    private void ria$minimapOverlay(MinimapSession session, ModuleRenderContext c,
                                    GuiGraphicsExtractor g, float partial, CallbackInfo ci) {
        // g.pose() is normally identity here; push/pop around your own transforms.
        // Draw in GUI coordinates relative to c.x/c.y (or the centered-enlarged locals, see below).
    }
}
```

* **Pin the descriptor.** `javap -v` shows a second `render` method:
  `render(Lxaero/hud/module/ModuleSession;Lxaero/hud/render/module/ModuleRenderContext;Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V`
  with flags `ACC_PUBLIC, ACC_BRIDGE, ACC_SYNTHETIC` (0x1041). Targeting `method = "render"` by name alone is ambiguous
  and can double-inject (the bridge delegates to the real method).
* Visibility/state gating is done by Xaero before the call (effects, `hideMinimapUnderScreen`, F3, enlarged map), so the
  hook only fires when the minimap is actually drawn.
* Enlarged map: `processor.isEnlargedMap()` chooses the `Enlarged` PIP state. If
  `MinimapProfiledConfigOptions.CENTERED_ENLARGED` is true, the renderer computes **locals**
  `renderX=(c.screenWidth-c.w)/2`, `renderY=(c.screenHeight-c.w)/2` (`MinimapRenderer.java:39-42`) and passes those to
  `renderState.update` / `renderOutsidePip`; **`c.x`/`c.y` themselves are not modified**. At the hook either capture the
  locals with MixinExtras `@Local` or recompute the same two lines; do not assume `c.x == renderX`.

### 4.3 Hook B — inside the PIP, after map pixels and before frame/waypoints

```java
@Mixin(value = xaero.common.minimap.render.MinimapRenderer.class, remap = false)
public abstract class MinimapPipOverlayMixin {

    @Shadow(remap = false) @Final protected PoseStack matrixStack;   // final field in MinimapRenderer

    @Inject(
        method = "renderMinimap(Lxaero/hud/minimap/module/MinimapSession;" +
                 "Lxaero/common/minimap/MinimapProcessor;IIIIDFIF" +
                 "Lxaero/lib/client/graphics/XaeroBufferProvider;)V",
        at = @At(
            value = "INVOKE",
            target = "Lxaero/common/minimap/render/MinimapRenderer;renderChunks(" +
                     "Lxaero/hud/minimap/module/MinimapSession;" +
                     "Lxaero/common/minimap/MinimapProcessor;" +
                     "Lnet/minecraft/world/phys/Vec3;" +
                     "Lnet/minecraft/resources/ResourceKey;" +
                     "DIIFFIZZIDDZZ" +
                     "Lxaero/common/settings/ModSettings;" +
                     "Lxaero/lib/client/graphics/XaeroBufferProvider;)V",
            shift = At.Shift.AFTER),
        remap = false)
    private void ria$drawUnderFrame(MinimapSession session, MinimapProcessor processor,
                                    int x, int y, int width, int height,
                                    double scale, float minimapScale, int size,
                                    float partial, XaeroBufferProvider cvc,
                                    CallbackInfo ci) {
        // matrixStack is already scaled by 1/mapScale (mapScale = scale/minimapScale)
        // frame is drawn at (x*mapScale + 9) / sizeFix ... in these units
    }
}
```

* At this point `matrixStack` is scaled by `1/mapScale` (`mapScale = (float)(scale / minimapScale)`,
  `renderMinimap` local 18). The map square is drawn at `scaledX + 9`, `scaledY + 9` with side `mapSize/2`
  where `scaledX = (int)(x * mapScale)` (bytecode offsets 560-586, 645-703). `x`/`y` here are the PIP-internal offsets
  (`horizontalPadding = 20*minimapScale`, `verticalPadding = 5*minimapScale`, passed by
  `MinimapPipRenderer.renderToTexture`).
* To draw you need **immediate-mode** APIs, because there is no `GuiGraphicsExtractor` in the PIP pass. Xaero's own
  pattern is `GuiGraphicsUtils.blit(Texture, PoseStack, x, y, u, v, w, h, blend)` or
  `ImmediateRenderUtil.texturedRect(...)`, with `new PreparedRenderType.Texture("Sampler0", view, sampler)`.
* Clip to the circle yourself when `shape == 1`; Xaero's ellipse clipping happens only for its own frame/tex drawing.
* `renderChunks` temporarily binds its own `scalingFramebuffer` and ends by restoring the PIP output target, so do not
  assume the current render target is still bound unless you verified `bindDefaultFramebuffer`/`restoreMainRenderTarget`
  semantics for the version.

### 4.4 `ModuleRenderContext` fields

`xaero/hud/render/module/ModuleRenderContext.java:3-17`:

```java
public int x;                        // module top-left, GUI-scaled
public int y;
public int w;                        // session.getWidth(screenScale) = configuredWidth*minimapScale/screenScale
public int h;
public boolean flippedVertically;
public boolean flippedHorizontally;
public final int screenWidth;        // Window.getGuiScaledWidth()
public final int screenHeight;       // Window.getGuiScaledHeight()
public final double screenScale;     // Window.getGuiScale()
```

`w`/`h` are computed by `HudRenderer.renderModule` (`HudRenderer.java:55-60`) and
`MinimapSession.getWidth/getHeight` (`MinimapSession.java:102-116`):

```java
getConfiguredWidth() = processor.getMinimapSize()/2 + 18;
getWidth(screenScale) = (int)(getConfiguredWidth() * minimapScale / screenScale);
```

### 4.5 Zoom API

`MinimapProcessor` (javap + `MinimapProcessor.java:86-151`):

```java
public int getMinimapSize();                 // enlarged ? 500 : configSize*2
public int getMinimapBufferSize(int size);   // 128..512
public boolean isEnlargedMap(); setEnlargedMap(boolean);
public double getMinimapZoom();              // current animated zoom
public double getTargetZoom();               // config ZOOM / ZOOM_ENLARGED, cave multiplier, cap 6.0
public void instantZoom();                   // snap current to target
public void updateZoom();                    // animate current toward target (0.8 factor)
```

`xaero.common.minimap.render.MinimapRenderer` also has `getZoom()/setZoom(double)` (field `zoom`, refreshed from
`processor.getMinimapZoom()` at the start of `renderMinimap`).

Overlay math in the PIP pass (`renderMinimap`): the map is centered on the player, `zoom` is blocks-per-pixel-ish:

```java
double scaledZoom = this.zoom * minimapScale / 2.0;   // passed to over-map renderers
```

Use `processor.getMinimapZoom()` (current, animated) rather than the config value if you need to match radar/waypoint
positions.

### 4.6 Circular vs square shape in 26.2

There are **no** `HudMod`/`ModSettings` boolean shape fields (grep of `xaero/common/settings/ModSettings.java` finds only
the legacy `minimapShape` config-key parser at line 383-384). Shape is a config option:

```java
Integer shape = (Integer) HudMod.INSTANCE.getHudConfigs().getClientConfigManager()
        .getEffective(MinimapProfiledConfigOptions.SHAPE);
boolean circle = shape == 1;   // 0 = square, 1 = circle
```

Evidence:

* `MinimapConfigConstants.java:86-87`:
  `MINIMAP_SHAPE_NAMES = { "gui.xaero_minimap_shape_square", "gui.xaero_minimap_shape_circle" }` → index 0 square, 1 circle.
* `MinimapProfiledConfigOptions.SHAPE` (`:591-597`), id `"minimap_shape"`.
* `xaero.common.minimap.render.MinimapRenderer` bytecode: `shape = config...SHAPE` (local 20) and
  `circleShape = shape == 1` (local 28); the frame branch tests `iload 32` / draws the ellipse when circle.
* `MinimapConfigClientUtils.getEffectiveNorthLocked(mapSize/2, shape)` also depends on shape (square + large size forces
  north-locked: `shape == 0 && mapSize > 180`).

Circle geometry: inner map diameter `mapSize/2` (i.e. radius `mapSize/4`), frame thickness 4, seam width 32
(`renderMinimap` locals 51-56). In `renderOutsidePip` GUI space the map square's top-left is
`c.x + 9/mapScale`, `c.y + 9/mapScale` with `mapScale = c.screenScale / minimapScale`; the circle centre is
`c.x + (9 + mapSize/4)/mapScale`, `c.y + (9 + mapSize/4)/mapScale`.

### 4.7 SIMMC comparison — confirmed / corrected

| SIMMC assumption (1.21.8, Xaero 1.39.13) | 26.2 / 26.6.2 reality |
|---|---|
| GUI mixin on `xaero.map.gui.GuiMap` | still correct class; the method is now `extractRenderState`, no longer `render` |
| Anchor `Lxaero/map/settings/ModSettings;renderArrow:Z` | **broken**: field does not exist in 1.47.2 (`ModSettings` only has `regionCacheHashCode`) |
| `import xaero.map.render.util.GuiRenderUtil` | **broken**: class is `xaero.lib.client.render.util.GuiRenderUtil` |
| `renderPreDropdown` for its toolbar | still valid; it is a UI layer above Xaero's buttons |
| Minimap anchor `Lxaero/common/minimap/render/MinimapRenderer;renderOutsidePip` | valid call, but it fires **after** frame/icons/waypoints are baked into the PIP texture (see §4.1). Its overlay sits above the whole minimap; fine for a HUD overlay, wrong if you need to be under the frame |
| `@Inject(method="render")` on the mini map renderer | ambiguous in 26.2: there is a synthetic bridge `render(ModuleSession,…)`; pin the full descriptor |
| `mapScale = scale / screenScale`, `screenX = width/2 + (worldX-cameraX)*mapScale` | correct, but `cameraX` is in map-block coordinates (world/`playerDimDiv`); divide world coords by the dimension divisor before subtracting (see §5.4) |

---

## 5. Input in 26.2

### 5.1 Exact signatures in `GuiMap` (javap `-p -s`)

```java
public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick); // (Lnet/minecraft/client/input/MouseButtonEvent;Z)Z
public boolean mouseReleased(MouseButtonEvent event);                     // (Lnet/minecraft/client/input/MouseButtonEvent;)Z
public boolean mouseScrolled(double mouseX, double mouseY,
                             double horizontal, double vertical);         // (DDDD)Z
public boolean keyPressed(KeyEvent event);                                // (Lnet/minecraft/client/input/KeyEvent;)Z
public boolean keyReleased(KeyEvent event);                               // same
public boolean charTyped(CharacterEvent event);                           // (Lnet/minecraft/client/input/CharacterEvent;)Z
```

**`mouseDragged` is not declared in `GuiMap`.** It is a default method on `GuiEventListener`
(`boolean mouseDragged(MouseButtonEvent, double dragX, double dragY)`) inherited through
`Screen → AbstractContainerEventHandler → ContainerEventHandler`. Mixin cannot inject into an inherited method through
`@Mixin(GuiMap.class)`; target `Screen`/`ContainerEventHandler` instead, or handle dragging yourself with
`mouseClicked`/`mouseReleased` plus cursor polling. Xaero itself pans by polling mouse position inside
`extractRenderState` (lines 1000-1047), not via `mouseDragged`.

Event classes (javap):

```java
public final class MouseButtonEvent extends Record implements InputWithModifiers {
    public double x(); public double y();          // GUI-scaled mouse position
    public int button();                            // 0 left, 1 right, 2 middle
    public int modifiers();                         // GLFW modifier bitmask
    public MouseButtonInfo buttonInfo();
    // default helpers from InputWithModifiers: hasShiftDown(), hasControlDown(), hasAltDown()
}
public final class KeyEvent extends Record implements InputWithModifiers {
    public int key(); public int scancode(); public int modifiers();
    public boolean isEscape();
}
public final class CharacterEvent extends Record {
    public int codepoint();                         // NOT char
    public String codepointAsString();
    public boolean isAllowedChatCharacter();
}
```

`event.button()` / `event.modifiers()`; use `GLFW.GLFW_MOUSE_BUTTON_LEFT`, `GLFW.GLFW_MOD_SHIFT/CONTROL/ALT` or the
`hasXDown()` helpers.

### 5.2 How to cancel

```java
@Inject(method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
        at = @At("HEAD"), cancellable = true, remap = false)
private void ria$click(MouseButtonEvent e, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
    if (myOverlayHit(e.x(), e.y())) {
        handle(e.button(), e.modifiers());
        cir.setReturnValue(true);   // consume: Xaero never sees this press
    }
}
```

* `CallbackInfoReturnable<Boolean>.setReturnValue(true)` + return = consumed.
* `setReturnValue(false)` is **not** "let Xaero continue" after an `@Inject` at HEAD — returning from the handler with a
  value does return that value. If you don't want to consume, just return without setting it.
* For void methods use `ci.cancel()`.
* Cancelling `mouseClicked` means `GuiMap` never sets `leftMouseButton.isDown`, so no drag starts. Cancelling
  `mouseScrolled` (return `true`) stops Xaero's zoom (`changeZoom` at line 739).
* Cancelling `keyPressed` at HEAD happens *before* Xaero's ESC handling (`super.keyPressed` at 2476 → `Screen.keyPressed`
  → `onClose`), so you can intercept keys while the map is open.

### 5.3 What Xaero itself does with clicks (26.2)

* `mouseClicked` (line 650):
  * `isMapNavigationInput(Type.MOUSE, event.button())` → return `true` immediately (zoom in/out bound to mouse buttons;
    `isMapNavigationInput` at line 2985 also treats keys 341/345).
  * `super.mouseClicked(event, doubleClick)` first (`Screen` routes to widgets) — if a widget handles it, returned `true`
    and Xaero skips the rest.
  * button 0: sets `leftMouseButton.isDown = clicked = true`, records `pressedAtX/Y` via `Misc.getMouseX/getMouseY`
    (**physical framebuffer pixels**, not GUI units: `xpos * windowWidth / screenWidth`).
  * button 1: sets `rightMouseButton.*`, `viewedOnMousePress = viewed`, copies `rightClickX/Y/Z/Dim/CoordinateScale`,
    notifies the minimap, and creates a `MapTileSelection` if there is no valid right-click element.
* `mouseReleased` (line 695):
  * left: if released within 5 px of press → `mapClicked(0, …)`; `mapClicked` only acts for `button == 1`, so a left
    click on a map element does **nothing** by default.
  * right: `mapClicked(1, …)` → `handleRightClick` → `GuiRightClickMenu.getMenu(target, …)`; i.e. the context menu opens
    **on release**, not on press.
* `viewed` is recomputed every frame by `MapElementRenderHandler.render` from the mouse's map coordinates; neither
  `viewed` nor `viewedOnMousePress` triggers a left-click action on the map itself. Waypoint/player "clicks" only exist
  inside the waypoint/player **list menus** (`SupportMods.xaeroMinimap.getWaypointMenuRenderer()`, lines 2063-2151).

### 5.4 Camera fields and coordinate math (1.47.2)

All fields confirmed in the jar (`javap -p`), same names/semantics as SIMMC's 1.39.13:

```java
private double cameraX, cameraZ;   // current camera in map-block coordinates
private double scale;              // physical framebuffer pixels per map block
private double userScale;          // animated zoom (target = destScale)
private double screenScale;        // Window.getGuiScale()
private static double destScale;   // zoom target, default 3.0
```

Definition chain (`GuiMap.java`):

```
screenScale  = mc.getWindow().getGuiScale();                                  // init(), line 316
multiplier   = min(winW,winH) <= 1100 ? 1.0 : min(winW,winH)/1080.0;          // lines 227-229, 989
scale        = userScale * multiplier;                                        // line 990
userScale    = zoomAnim.getCurrent();  destScale = target;                    // lines 1055-1063
destScale    = clamp(destScale, 0.0625, 50)  // or 0.001953125..1e6 with unlimited options; lines 787-806
```

Rendering transform (`lines 1234-1272`):

```
FBO pixel = (windowW/2, windowH/2) + (1/screenScale) * fboScale * (block - flooredCamera)
final blit scales primaryScaleFBO by secondaryScale = scale/fboScale
=> 1 map block = screenScale⁻¹ * scale GUI pixels
```

Therefore, for **GUI coordinates** (what `GuiGraphicsExtractor` uses):

```java
double mapScale = scale / screenScale;                       // GUI px per map block
double screenX  = width  / 2.0 + (worldX / dimDiv - cameraX) * mapScale;
double screenY  = height / 2.0 + (worldZ / dimDiv - cameraZ) * mapScale;
// inverse:
double mapBlockX = (mouseX - width/2.0) / mapScale + cameraX;   // * dimDiv for raw world X
```

Yes: `screenY` grows with +Z (the FBO pass uses `scale(fboScale, -fboScale)` and draws at
`textureZ - flooredCameraZ`, so the mouse-to-world math in `GuiMap` at lines 1049-1052 is the same sign convention:
`mousePosZ = mouseFromCentreY / scale + cameraZ`).

`dimDiv`: `playerDimDiv` is computed at lines 825-836 as
`mapProcessor.getMapWorld().getCurrentDimension().calculateDimDiv(worldDimensionTypeRegistry, player.level().dimensionType())`.
It is 1.0 for overworld/end and 8.0 in the Nether. `cameraX/cameraZ` are already divided by it (`scaledPlayerX` at line
835). SIMMC's formula omits this divisor; that is only valid when `dimDiv == 1`.

To map a desired on-screen zoom to Xaero fields (all `@Shadow`-able):

```java
// desired: d GUI px per block
double multiplier = getScaleMultiplier(Math.min(win.getWidth(), win.getHeight())); // private, shadow or reproduce
destScale = d * screenScale / multiplier;
userScale = destScale;      // skip animation
zoomAnim  = null;           // private; shadow to clear
```

`getScaleMultiplier` is private but trivial to reproduce:
`min <= 1100 ? 1.0 : min / 1080.0` (`GuiMap.java:227-229`).

---

## 6. Toolbar button placement on the world map

### 6.1 `init()` and existing button geometry (GUI units)

`GuiMap.init()` (`GuiMap.java:243-505`) adds textured `GuiTexturedButton`s with `addRenderableWidget`. Exact geometry:

| widget | x | y | size | line |
|---|---|---|---|---|
| `settingsButton` | `0` | `0` | 30×30 | 321-325 |
| `caveModeButton` | `0` | `height-40` | 20×20 | 258-260 |
| `dimensionToggleButton` | `0` | `height-60` | 20×20 | 267-269 |
| `hopButton` | `0` | `height-100` | 20×20 | 278-280 |
| `hopInputBox` (when hop menu) | `20` | `height-100` | 75×20 | 284-285 |
| `attachedCameraButton` | `0` | `height-120` | 20×20 | 295-310 |
| `waypointsButton` | `width-20` | `height-20` | 20×20 | 348-351 |
| `renderWaypointsButton` | `width-20` | `height-40` | 20×20 | 375-390 |
| `playersButton` | `width-20` | `height-60` | 20×20 | 393-396 |
| `radarButton` | `width-20` | `height-80` | 20×20 | 408-423 |
| `claimsButton` | `width-20` | `height-100` | 20×20 | 426-441 |
| `exportButton` | `width-20` | `height-120` | 20×20 | 445-448 |
| `keybindingsButton` | `width-20` | `height-140` | 20×20 | 460-463 |
| `zoomOutButton` | `width-20` | `height-160` | 20×20 | 479-481 |
| `zoomInButton` | `width-20` | `height-180` | 20×20 | 470-472 |
| top-right map icon (blit, not a widget) | `width-34` | `2` | 32×32 | 2195 |

`width`/`height` are `Screen.width/height` (GUI-scaled). The only free rectangle at the very top is between
`x = 30` (right edge of settings) and `x = width-34` (left edge of the map icon).

### 6.2 Recommendation

**Use a real widget added at the tail of `GuiMap.init()`.** It is the cleanest because:

* `Screen.mouseClicked` (called by `GuiMap.mouseClicked` at line 655 via `super`) already dispatches to child widgets
  before Xaero's map-drag logic; no manual hit testing, focus, narration or tab-order work.
* Widgets render in `Screen.extractRenderState`, i.e. the same UI layer as Xaero's buttons, above the map, below
  `renderPreDropdown`, dropdowns and tooltips.
* `init()` re-runs on resize/`rebuildWidgets()` (`Screen.rebuildWidgets()` clears widgets then calls `init()`), so a TAIL
  injection re-adds exactly one button each time.
* Vanilla tooltips come for free via `Button.Builder.tooltip(...)`; Xaero's `GuiTexturedButton` matches the visual style
  if you want that.

```java
@Mixin(value = GuiMap.class, remap = false)
public abstract class GuiMapButtonMixin {

    @Inject(method = "init()V", at = @At("TAIL"), remap = false)
    private void ria$addToggleButton(CallbackInfo ci) {
        GuiMap self = (GuiMap) (Object) this;          // addRenderableWidget is public on GuiMap
        Button b = Button.builder(
                Component.translatable("gui.ria_xaero_map.toggle_overlay"),
                btn -> RiaOverlayState.toggle())
            .bounds(self.width - 60, 2, 20, 20)        // free space left of the 32px map icon
            .tooltip(Tooltip.create(Component.translatable("gui.ria_xaero_map.toggle_overlay.tooltip")))
            .build();
        self.addRenderableWidget(b);
    }
}
```

`Button.Builder` (javap): `pos/width/size/bounds/tooltip/createNarration/build`; `AbstractWidget.setTooltip(Tooltip)` also
exists. `addRenderableWidget` is `protected` in `Screen` but **overridden `public` in `GuiMap`** (`GuiMap.java:231`), so a
cast to `GuiMap` is enough — the mixin class does not need to extend `ScreenBase` (which would require declaring a
constructor matching `ScreenBase(Screen, Screen, Component)`).

If you want the exact Xaero look, replace `Button` with `GuiTexturedButton`:

```java
new GuiTexturedButton(x, y, 20, 20,
    /*u*/ 197, /*v*/ 0, /*w*/ 16, /*h*/ 16,
    WorldMap.guiTextures, this::onToggle,
    () -> new xaero.lib.client.gui.widget.Tooltip(Component.literal("…")),
    256, 256);
```

Trade-off: `GuiTexturedButton` couples you to Xaero's GUI classes/constructor (stable in 1.47.2, but internal). Vanilla
`Button` is the lower-risk choice.

**Do not** draw the toggle in `renderPreDropdown` and hit-test it in `mouseClicked`: it works (SIMMC does exactly that),
but you re-implement focus/narration/tooltip/hover, you must consume clicks before Xaero's drag starts, and you must
recompute its rectangle in two places. Use W2 only for larger custom panels/toolbars that are not simple buttons.

Placement alternatives if `width-60,2` collides with another addon: `(32, 2, 20, 20)` right of settings, or
`(width-60, 2)` (recommended) leaving a 6 px gap to the icon at `width-34`.

---

## 7. Marker hit-testing and click routing

### 7.1 Xaero's hover/click machinery

* `viewed : HoveredMapElementHolder<?,?>` — set every frame by
  `WorldMap.mapElementRenderHandler.render(...)` (line 1802) from the mouse's map-space coordinates. It is used for:
  * tooltip at line 2213-2216 (`hoveredElementTooltipHelper`), drawn **after** `super`/buttons;
  * right-click target: `getHoverTarget()` returns `rightClickMenu != null ? rightClickMenu.getTarget() : viewed`
    (line 2711).
* `viewedOnMousePress` — snapshot of `viewed` taken on right-button press (line 669), so the context menu applies to the
  element under the cursor at press time (`mapClicked` line 2415).
* `MapMouseButtonPress leftMouseButton/rightMouseButton` — `{isDown, clicked, pressedAtX, pressedAtY}`
  (`MapMouseButtonPress.java:3-8`). `clicked` is a one-frame flag cleared at line 2239. Left press is only used for
  panning/velocity (lines 1000-1047) and for the waypoint/player list menus; there is **no left-click action on a map
  element**.
* `rightClickMenu : GuiRightClickMenu` — created on right-button **release** via `mapClicked(1,…)` → `handleRightClick`
  (`GuiRightClickMenu.getMenu(target, …)`, lines 2439). Rendered at line 2204, i.e. above everything drawn in `super`
  (including your widget layer) and above `renderPreDropdown`.
* `mapTileSelection : MapTileSelection` — created on right press if no valid element (line 680), updated while dragging
  (1110-1112) and rendered as a highlighted chunk rectangle (1704-1753).

### 7.2 Conflicts and safe routing

The only real conflicts for a mod's own left-click UI are:

1. **Panning.** If you don't consume a press on your overlay, `leftMouseButton.isDown` becomes true and the map starts
   panning under your cursor. Consume the press (`cir.setReturnValue(true)`) when the cursor is over your UI.
2. **Right-click context menu.** If you want your own right-click behavior over your overlay, consume button 1 at
   `mouseClicked` HEAD. Because Xaero opens its menu on *release*, consuming the press is enough (`rightMouseButton.isDown`
   never becomes true → `mapClicked(1,…)` not called), but consume `mouseReleased` too for safety and to prevent
   `onInputRelease` shortcuts.
3. **Tooltip overdraw.** Xaero's hover tooltip (line 2213) is drawn after buttons and will appear over your panel even if
   you consumed clicks. `viewed` is a private non-final field; shadow it and null it in W0/W1 when the cursor is inside
   your panel:

   ```java
   @Shadow(remap = false) private HoveredMapElementHolder<?, ?> viewed;
   // in W0/W1 inject:
   if (overlayOwns(mouseX, mouseY)) this.viewed = null; // suppress Xaero tooltip for this frame
   ```

   This does not affect `viewedOnMousePress` (which is only set on right press), so right-click routing for elements not
   under your overlay is unchanged.
4. **Map navigation bindings.** `GuiMap.mouseClicked` swallows clicks whose button is bound to zoom in/out before doing
   anything else (line 651). An `@Inject` at `HEAD` runs before that, so you can still claim them first.
5. **`hiddenUI`.** When `GuiMap.hiddenUI` is true, `super.mouseClicked` is not called (`!hiddenUI && super…`, line 655),
   so widgets are inert. Check `GuiMap.hiddenUI` in your hit-test if you want UI that also hides.

Because Xaero never performs a left-click action on map markers, **you do not need to clear `viewed` to "steal" a marker
click"** — just consume the press if the cursor is over your own overlay, and leave everything else untouched.

---

## 8. Mixin declaration for this 26.2 project

### 8.1 `remap` and refmaps

Evidence from this workspace:

* `gradle.properties`: `minecraft_version=26.2`, `loom_version=1.19-SNAPSHOT`, no mappings dependency in `build.gradle`
  (only `minecraft`, loader, Fabric API, and the Xaero jars).
* The built mixin config `build/resources/client/ria-xaero-map.client.mixins.json` has **no `refmap` key**, and
  `jar tf build/libs/ria-xaero-map-1.0.0.jar` contains only the two `*.mixins.json` files (no `*.refmap.json`).
  The existing `ExampleClientMixin` template targets `Minecraft.class` without `remap = false`; that is valid here
  because 26.2 names are final, but Xaero-target mixins should still declare it.
* 26.x has no obfuscation/mappings, so a "remap" is an identity mapping.

Practical rules:

* Put **`remap = false` on every Xaero-target mixin** (class, `@Shadow`, `@Inject`). It is technically a no-op in this
  exact toolchain, but it states intent, and it prevents a future Loom/mapping change from trying to remap
  `xaero.map.gui.GuiMap`/`extractRenderState` (which would silently break or hard-fail).
* Do **not** add a `"refmap"` entry to the mixin JSON. There is no refmap to point at.
* `@Mixin(value = GuiMap.class, remap = false)` works because the Xaero jars are `compileOnly` dependencies. If you want
  the mod to load even when Xaero is absent, use `@Mixin(targets = "xaero.map.gui.GuiMap", remap = false)` plus
  `required: false` in a dedicated mixin config and runtime guards.
* `compatibilityLevel: "JAVA_25"` matches `build.gradle` (`options.release = 25`).
* `injectors.defaultRequire = 1` is fine for critical hooks; for optional/version-fragile hooks set
  `require = 0` on the annotation and verify at runtime (log once), otherwise a Xaero update crashes the game.

### 8.2 `@Mixin(priority = …)`

* Default is `1000`. Higher priority = applied earlier; lower = applied later.
* Do not rely on priority for visual ordering. Ordering of same-target injections between mods is not a stable contract;
  use `nextStratum()`/insertion order inside your own code, or inject at different anchors (W0 vs W1 vs W2).
* SIMMC's `priority = 1100` was to apply before other addons; you only need a non-default priority if you have a concrete
  conflict (e.g. another mixin `@Redirect`s the same call).

### 8.3 Recommended mixin JSON (client)

```json
{
  "required": true,
  "package": "wander.riamap.client.mixin",
  "compatibilityLevel": "JAVA_25",
  "client": [
    "GuiMapOverlayMixin",
    "MinimapOverlayMixin"
  ],
  "injectors": { "defaultRequire": 1 },
  "overwrites": { "requireAnnotations": true }
}
```

No `refmap`.

### 8.4 Which hooks are version-fragile?

| hook | fragility | why |
|---|---|---|
| `GuiMap.extractRenderState` method name | **high across MC majors** | renamed from `render` in 1.21.x to `extractRenderState` in 26.x |
| `ScreenBase.extractRenderState` INVOKE (W1) | low | superclass call must exist; owner/descriptor stable |
| `ImprovedFramebuffer.bindDefaultFramebuffer` INVOKE (W0) | low–medium | Xaero-internal but semantically the FBO→GUI boundary |
| `MapElementRenderHandler.render` INVOKE (W-1) | **high** | 17-arg descriptor with many version-added params |
| `MultiTextureRenderTypeRendererProvider.draw` ordinal | high | ordinal breaks if a flush is added |
| `GuiMap` `cameraX/cameraZ/scale/userScale/screenScale/destScale` shadows | medium | names stable 1.16→1.47, but private and could be renamed/refactored |
| `GuiMap.init` TAIL + widget | low–medium | `init()` is a vanilla Screen contract; Xaero could restructure buttons but not remove init |
| `GuiMap.mouseClicked/keyPressed/charTyped/mouseScrolled` | low | vanilla input overrides; descriptors changed in 26.x (event records) |
| `ScreenBase.renderPreDropdown` (W2) | low–medium | XaeroLib-specific but long-lived |
| `hud MinimapRenderer.render` | medium | the method name is still `render`, but the first arg changed to `MinimapSession` and a synthetic bridge `render(ModuleSession,…)` exists; pin the descriptor |
| `common MinimapRenderer.renderOutsidePip` | low–medium | stable since 1.20-ish |
| `common MinimapRenderer.renderMinimap` / `renderChunks` (Hook B) | **high** | long descriptors, `Vec3`/`ResourceKey`/`ModSettings` args changed before |
| `ModSettings` field anchors (as used by SIMMC) | **broken** | `renderArrow` removed in 1.47.2 |

---

## 9. Concrete implementation plan (what to write first)

1. **State/owner class** `RiaOverlayState` (client): holds `DynamicTexture`, `Identifier`, visibility toggle, tile cache.
2. **`GuiMapOverlayMixin`**
   * `@Inject` W0 (`bindDefaultFramebuffer` AFTER) → draw the map-anchored overlay with `guiGraphics.blit(...)`, computing
     `mapScale = scale / screenScale` and using `cameraX/cameraZ`; guard `!GuiMap.hiddenUI`.
   * `@Inject` `init()V` TAIL → `Button.builder(...).bounds(width-60, 2, 20, 20)`.
   * `@Inject` `mouseClicked` HEAD (cancellable) → consume clicks over your panels (only if you draw custom panels in
     W0/W2; the widget handles itself).
   * Optional `@Inject` `keyPressed` HEAD → toggle key handling before Xaero closes the screen.
3. **`MinimapOverlayMixin`**
   * `@Inject` hud `render(...)` before `renderOutsidePip` → draw HUD markers in GUI space at `c.x/c.y`, clipped to circle
     when `SHAPE == 1`.
4. **Texture pipeline** (client, `Minecraft.execute`):
   * decode tiles off-thread → `NativeImage` → `DynamicTexture` on render thread → `TextureManager.register`.
   * use `RenderPipelines.GUI_TEXTURED` and the 12-arg `blit` for tiles.
5. **Fail-soft**: wrap every overlay body in `try/catch (Throwable)` with a one-time "disabled" flag; `require = 0` on the
   W-1/Hook-B fragile injections.

---

## 10. Evidence, discrepancies and uncertainties

### 10.1 Decompiled sources vs. jar

* `reference/xaero-mm-src/xaero/common/minimap/render/MinimapRenderer.java:142` reads
  `minimap.updateZoom(); this.zoom = minimap.getMinimapZoom();`
  but the 26.6.2 bytecode at the same place calls
  `MinimapProcessor.updateZoom()` / `MinimapProcessor.getMinimapZoom()` (`invokevirtual #151`, `#154`), and
  `xaero.hud.minimap.Minimap` has **no** `updateZoom`/`getMinimapZoom` methods. The decompiled tree is therefore from a
  slightly different build (or partially re-decompiled), so all hook targets in this report were taken from `javap`.
* Reference line numbers in this report are still given from `reference/` because that is what the implementer will read;
  bytecode offsets are given alongside for the critical anchors.

### 10.2 Uncertain / needs in-game verification

* **Exact visual result of W-1** (drawing into `immediateRenderFBO` between `mapElementRenderHandler.render` and the
  frame flush) has not been executed here; the ordering is proven from bytecode, but blend/depth state at that exact
  instruction is Xaero-internal. Verify with a test quad. The safe fallback is W0.
* **Whether `@Inject(method = "render")` (no descriptor) would also hit the synthetic bridge** on the minimap renderer.
  `javap -v` flags are `ACC_PUBLIC, ACC_BRIDGE, ACC_SYNTHETIC`, and Mixin's member matching does not guarantee skipping
  synthetics. Always pin the descriptor — then the question is moot.
* **`GuiRenderState.addGuiElement` bounds-based insertion** is proven from bytecode, but the practical ordering of many
  overlapping translucent panels can still surprise; when exact layering is required, call
  `guiGraphics.nextStratum()` before your content (this pushes it into a new top-level layer, above everything enqueued
  so far).
* **`flushGUI()` mid-frame** executes the queue immediately. Xaero does it (`ConfirmScreenBase`), but it also resets the
  queue and `firstDrawIndexAfterBlur`; avoid it unless you actually mix immediate-mode drawing. It can also drop tooltip
  states you set before the flush (they are deferred elements; `extractDeferredElements` runs later).
* **Dimension divisor**: `calculateDimDiv` semantics for custom datapack dimensions (non-8/1 coordinate scales) were not
  exercised; use the method, not a hard-coded 1/8.

### 10.3 Useful commands for re-verification after a Xaero update

```powershell
# method/field inventory
& 'D:\java\bin\javap.exe' -p -s -classpath libs\xaeroworldmap-fabric-26.2-1.47.2.jar xaero.map.gui.GuiMap
& 'D:\java\bin\javap.exe' -p -s -classpath libs\xaerominimap-fabric-26.2-26.6.2.jar xaero.common.minimap.render.MinimapRenderer

# exact bytecode anchors (search for the INVOKE lines)
& 'D:\java\bin\javap.exe' -c -p -classpath libs\xaeroworldmap-fabric-26.2-1.47.2.jar xaero.map.gui.GuiMap |
    Select-String 'bindDefaultFramebuffer|MapElementRenderHandler.render|ScreenBase.extractRenderState|addGuiElement'

# confirm a class/package still exists
& 'D:\java\bin\jar.exe' tf libs\xaeroworldmap-fabric-26.2-1.47.2.jar | Select-String 'GuiRenderUtil|ImprovedFramebuffer'
```

`tools/research/dump-xaero-anchors.ps1` automates the above (read-only; writes nothing). On a default Windows
PowerShell policy, run it as
`powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools\research\dump-xaero-anchors.ps1`.
