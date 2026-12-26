# SIMMC-Xaero-Map → RIA Xaero Map (MC 26.2 / Dynmap) port blueprint

Status: implementation-ready research note. Nothing here has been coded yet; `src/` and build files are untouched.

## 0. Sources, versions and method

| Item | Value |
|---|---|
| Reference mod | `离线代码参考库/SIMMC-Xaero-Map`, git `5ab794ff033a82f301a8be38087eb6f402c891b6` ("Initial public release", 2026-07-21) |
| Reference size | 112 main-source Java files / 9 340 lines + 55 test files / 9 145 lines = 167 files / 18 485 lines |
| Reference target | Minecraft 1.21.8, Yarn names, Fabric Loader 0.17.3, Xaero World Map 1.39.13, Xaero Minimap 25.2.16 |
| New target | Minecraft 26.2, **official (Mojang) names at runtime**, Fabric Loader 0.20.1, Fabric API 0.161.0+26.2, Xaero World Map **1.47.2**, Minimap **26.6.2**, XaeroLib 1.8.5 (`libs/`, `gradle.properties`) |
| New mod id / package | `ria-xaero-map` / `wander.riamap` (`src/main/resources/fabric.mod.json`) |
| Backend | Dynmap instead of squaremap |
| 26.2 jars inspected | `D:\something\.gradle-home\caches\fabric-loom\minecraftMaven\net\minecraft\minecraft-clientonly-deobf\26.2\minecraft-clientonly-deobf-26.2.jar`, `…\minecraft-common-deobf-26.2.jar` (via `D:\java\bin\javap.exe`) |
| Xaero 26.2 sources inspected | `reference/xaero-wm-src` (316 files), `reference/xaero-mm-src` (542 files), plus `libs/*.jar` via `javap` |
| Dynmap evidence | `离线代码参考库/MapLink/common/.../connections/DynmapConnection.java`, `configurations/DynmapConfiguration.java`, `mapUpdates/DynmapMarkerUpdate.java`, `mapUpdates/DynmapPlayerUpdate.java` |

**Reading convention.** `path:line` always refers to the *reference* mod unless it starts with `reference/xaero-…` (26.2 decompiled Xaero source) or `libs/…`. Reference paths are abbreviated: `SimmcMapClient.java:45` = `离线代码参考库/SIMMC-Xaero-Map/src/main/java/cn/simmc/map/SimmcMapClient.java:45`.

### 0.1 The twelve decisions an implementer must not re-litigate

1. **The reference GUI is not a widget toolkit.** `MapToolbar` is state only (37 lines); everything is painted by `WorldMapUiController` with `fill()` + `drawText()` at hard-coded constants. Keep the *interaction model*, throw away the painting code.
2. **26.2 has no immediate-mode `DrawContext`.** `extractRenderState` *collects* `GuiElementRenderState` objects; Xaero itself submits its map FBO through `Minecraft.gameRenderer.gameRenderState().guiRenderState.addGuiElement(...)` (`reference/xaero-wm-src/xaero/map/gui/GuiMap.java:948-968`). The port must do the same. `xaero.map.render.util.GuiRenderUtil` is gone, but the helper **moved to XaeroLib**: `xaero.lib.client.render.util.GuiRenderUtil` (in `libs/xaerolib-fabric-26.2-1.8.5.jar`) now exposes `flushGUI()` **and** `submitBlit(GuiGraphicsExtractor, RenderPipeline, GpuTextureView, GpuSampler, int x, int y, int w, int h, float u0, float v0, float u1, float v1, int color)` — use `submitBlit` for tile/icon quads, it is the least fragile path.
3. **The old mixin anchor is dead.** `ModSettings.renderArrow` is gone in 1.47.2. New anchor proposal in §6.4.
4. **Tile LOD rule: keep the on-screen tile size in `(tileSize/2, tileSize]`.** `TileZoomSelector.baseBoundary` = `2^(z-maxZoom-1)` is algebraically `(tileSize/2) / tileWorldSpan(z)`; pick the largest zoom whose tile still covers more than `tileSize/2` on-screen pixels, with 1.08 hysteresis (`TileZoomSelector.java:12-45`). Upscaling only happens past the `maxZoom` clamp.
5. **`WorldMapRenderSession.render` assumes all visible tiles share one zoom** (`WorldMapRenderSession.java:103-114`). Preserve that invariant or the span math silently breaks.
6. **GPU work is client-thread-only and enforced**: `SquaremapTileRenderer.requireClientThread()` (`:844-846`). Disk/network/decode run on executors; uploads happen only in `drainUploads` (`:272-309`).
7. **Identity is immutable per session**: a `WorldMapRenderSession` may not change profile; changing server ⇒ close + install new session (`WorldMapSessionSlot.java:13-25`, `WorldMapRenderSession.java:73-76`).
8. **Every cache write is index-first + atomic**: temp file, `force(true)`, `ATOMIC_MOVE`, quarantine on corruption (`cache/AtomicFiles.java:17-50`, `TileDiskCache.java:199-229`).
9. **Fail closed**: any draw exception disables the overlay for the session and prints one chat warning (`integration/XaeroCompatibility.java:22-39`).
10. **Xaero's `cameraX/cameraZ` are dimension-scaled** (divided by `playerDimDiv`, `GuiMap.java:825-836`); overworld div is 1.0. Keep that assumption explicit or gate on dimension.
11. **Runtime names are official in 26.2** (the shipped Xaero jar contains `net.minecraft.client.gui.GuiGraphicsExtractor`, `MouseButtonEvent`, …). The 1.21.8 `{"render","method_25394"}` pairs must collapse to a single official name.
12. **Dynmap is a different resource model**: `sets/markers/areas/circles/lines` + `_markers_` JSON + `standalone`/`up` feeds, not `tiles/<world>/settings.json` + `markers.json` (§5.6, §8).

---

## 1. Subsystem inventory

Legend — Difficulty: **L** = mechanical rename/port, **M** = needs API or model adaptation, **H** = must be redesigned.
Recommendation: **copy** = copy with package rename and ≤20 lines of edits, **adapt** = keep structure, change types/URLs/anchors, **rewrite** = squaremap/1.21.8 assumptions make it cheaper to rewrite.

Paths below are relative to `离线代码参考库/SIMMC-Xaero-Map/src/main/java/cn/simmc/map/` (abbreviated `…/`).

### 1.1 Entry point & lifecycle

| Class (lines) | Responsibility | Key collaborators | Diff | Rec |
|---|---|---|---|---|
| `SimmcMapClient` (404) | Client entrypoint; owns static state: `WORLD_MAP` fallback overlay, `WORLD_MAP_SESSION`, `WORLD_MAP_UI`, `SELECTED`, full-world mode; wires Fabric join/disconnect/tick; builds the runtime (HTTP, schedulers, coordinator, tile renderer, icon loader, session); exposes every render/input entry point used by mixins | everything | **H** | **rewrite** (split: `RiaMapClient` bootstrap + `render/WorldMapSurfaceRenderer` + `gui/` controller; drop static catch-all) |

### 1.2 `config/*`

| Class (lines) | Responsibility | Collaborators | Diff | Rec |
|---|---|---|---|---|
| `config/SimmcMapConfig` (372) | Immutable-ish record-like config (`copy()` on every `withX`), JSON via Gson, clamps, URL/host validation, striped-lock atomic save | `ServerActivationService`, GUI | **M** | **adapt** (add `version`, worlds map, wiki, Dynmap keys; keep validation + atomic save verbatim) |
| `config/ConnectionProfile` (4) | `record (baseUrl, worldKey)` | coordinator, tile source | **L** | **adapt** → `record MapProfile(String profileId, String baseUrl, String worldKey, String mapPrefix, String dimensionId)` |
| `config/ServerActivationService` (70) | Exact-host activation: strips port, lowercases, trims trailing dots; `play.simmc.cn` ⇒ default profile; else custom host | config | **L** | **adapt** (host allowlist + `always` mode for single-player) |

### 1.3 `network/*`

| Class (lines) | Responsibility | Collaborators | Diff | Rec |
|---|---|---|---|---|
| `network/SquaremapHttpClient` (282) | Bounded async HTTP: request coalescing by (URI, validators), ETag/If-None-Match, 304, per-request timeout, body size cap, subscriber fan-out, full teardown | `HttpResult`, `HttpStatus`, `HttpValidators` | **L** | **copy** as `net/MapHttpClient` (rename only) |
| `network/HttpSquaremapDataSource` (78) | Builds squaremap URLs: `tiles/<world>/settings.json`, `tiles/<world>/markers.json`, `tiles/players.json` | client, coordinator | **H** (URL shape) | **rewrite** as `net/DynmapDataSource` |
| `network/HttpTileSource` (85) | Tile URL `tiles/<world>/<zoom>/<x>_<z>.png`; maps `HttpResult`→`TileFetchResult` | `TileSource`, `TileKey` | **M** | **adapt** (`DynmapTileSource`, URL + zoom convention) |
| `network/IconResourceLoader` (245) | Bounded icon fetch + PNG structural validation (chunk walk, CRC, IHDR/IDAT/IEND, ≤1024², ≤1 048 576 px) + disk cache + bundled fallback; queue cap 2 threads/32 slots | `IconDiskCache`, `IconTextureRegistry` | **M** (URL) | **adapt** (`/images/icon/registered/` → Dynmap `tiles/_markers_/<icon>.png` or `/faces/32x32/<player>.png`) |
| `network/RefreshCoordinator` (484) | Marker/player refresh state machine: cadences, generation counters, in-flight coalescing, jittered exponential backoff, snapshot restore with player-staleness, atomic publish | parsers, `SnapshotDiskCache` | **L** | **copy** (inject Dynmap parsers; cadences from config) |
| `network/{HttpResult,HttpStatus,HttpValidators,Cancellable,IconBytes,IconSource,IconUploadSink,RegisteredIconLoader,SquaremapDataSource}` (total 60) | Small value types / seams | — | **L** | **copy** |

### 1.4 `parse/*`

| Class (lines) | Responsibility | Diff | Rec |
|---|---|---|---|
| `parse/SquaremapSettingsParser` (125) | `zoom{min,max,extra,def}`, `spawn{x,z}`, `tile_size`, `marker_update_interval`, `tiles_update_interval`, `player_tracker{enabled,update_interval}` | **H** | **rewrite** → `DynmapConfigParser` (`worlds[]`, `maps[]{prefix,scale}`, `updaterate`, `MAP_SIZE`) |
| `parse/SquaremapMarkersParser` (336) | Top-level layer array; polygon (single- or multi-part, holes), polyline, icon (`point/size/anchor/tooltip_anchor/icon`); style (`color`,`fillColor`,`weight`,`opacity`,`fillOpacity`); HTML tooltip/popup sanitized | **H** | **rewrite** → `DynmapMarkersParser` (`sets → markers/areas/circles/lines`) |
| `parse/PlayersParser` (122) | Squaremap player array/`{players:[]}`; rejects `hidden≠false`, missing uuid/name, non-finite coords; per-entry tolerance | **H** (shape) | **rewrite** → `DynmapPlayersParser` (`{timestamp, players:[{account,world,x,y,z}]}`) |
| `parse/LandDetailsParser` (281) | Label-driven parser of the Chinese *Lands* popup HTML (`所有者/国家/玩家/领土…`) | **H** | **rewrite** (RIA marker `desc` / wiki infobox) |
| `parse/HtmlTextSanitizer` (144) | jsoup-based bounded HTML→plain text (131 072 in / 65 536 out / 10 000 nodes / depth 256, strips script/style/noscript/template) | **L** | **copy** (jsoup already a dependency of the new project) |

### 1.5 `cache/*`

| Class (lines) | Responsibility | Diff | Rec |
|---|---|---|---|
| `cache/AtomicFiles` (51) | Atomic write (temp + `force(true)` + `ATOMIC_MOVE`, fallback copy) and `.corrupt-<epoch>-<uuid>` quarantine | **L** | **copy** |
| `cache/TileDiskCache` (677) | Binary tile container (MAGIC `0x53494D54`, VERSION 2), SHA-256(key).tile, `.tile-index` (MAGIC `0x53494D58`), LRU eviction with pins, quarantine, bounded reads | **M** (TileKey type) | **copy** with key-type change |
| `cache/SnapshotDiskCache` (175) | JSON container v2: settings+markers+players raw strings + validators + timestamps; bounds checks; quarantine | **M** (payload names) | **adapt** (`dynmapConfigJson`, `markersJson`, `playersJson`) |
| `cache/IconDiskCache` (123) | Per-icon binary container (MAGIC `0x53494D49`, VERSION 1), SHA-256 filename, striped locks | **L** | **copy** |
| `cache/{TileCacheEntry,SnapshotCacheEntry,IconCacheEntry,IconCacheStore}` (48) | Records/interfaces | **L** | **copy** |

### 1.6 `model/*`

| Class (lines) | Responsibility | Diff | Rec |
|---|---|---|---|
| `model/MapSnapshot` (14), `MapLayer` (21) | Immutable snapshot; layer `id,name,order,zIndex,defaultHidden,showControls,timestamp,markers` | **L** | **copy** (add `themeColor`, `locked`) |
| `model/MapMarker` (10) sealed + `PolygonMarker` (26), `PolylineMarker` (20), `IconMarker` (26), `MarkerStyle` (19), `PolygonPart` (7), `MapPoint` (8) | Marker algebra; icon keeps `point/size/anchor/tooltipAnchor` | **M** | **adapt** (Dynmap `Area`→PolygonMarker, `Line`→PolylineMarker, `Circle`→tessellated PolygonMarker, `Marker`→IconMarker) |
| `model/LandDetails` (50) | Structured Lands fields (15 components) | **H** | **rewrite** (`RiaPlaceDetails` for wiki/desc) |
| `model/SearchEntry` (43), `OnlinePlayerEntry` (18) | Search projection + stable key; player with optional position | **L** | **copy** |
| `model/SquaremapWorldSettings` (51) | `tileSize,minZoom,maxZoom,extraZoom,defaultZoom,spawn,updateIntervals,playerTracker`; `signature()=tileSize+'-'+minZoom+'-'+maxZoom` | **H** | **rewrite** → `model/TileScheme` (`tilePixelSize`, `blocksPerTileAtZoom`, `minZoom`, `maxZoom`, `signature()`, `spanPixels(zoom)`) |

### 1.7 `render/*`

| Class (lines) | Responsibility | Collaborators | Diff | Rec |
|---|---|---|---|---|
| `render/WorldMapRenderSession` (166) | Per-connection composition: `SessionInput`, `accept`, `render(Surface, View, RequestContext)`, GPU invalidate, close (releases icons→loader→tiles) | tile source, icon registry, overlay | **M** | **adapt** (rename `SquaremapWorldSettings`→`TileScheme`; keep structure) |
| `render/SquaremapTileRenderer` (1 216) | Tile pipeline: zoom stabilize, viewport→ring-ordered visible tiles, request budget, disk-first load, decode, completed-queue, GPU LRU with pins/protected keys, parent fallback, revalidation + backoff, pin persistence | `TileDiskCache`, `TileSource`, `TileDecoder`, `TextureBackend` | **H** | **adapt + split** → `TileRenderer` (generic) + `DynmapTileSource`; extract `TileScheme` and a `GpuHandle` record |
| `render/MinimapOverlayRenderer` (60) | Pure minimap view + `Clip` + circular hit test; base visible blocks 128 | overlay | **L** | **copy** (constants may change with Dynmap tile size) |
| `render/LayerRenderer` (280) | Prepare (order by zIndex→order→source), spatial index, cull, project, LOD, stroke/fill/icon commands, hit test | `SpatialIndex`, `PolygonRenderCache`, `ScaledStroke`, `ScaledIconGeometry` | **M** | **adapt** (drop hard-coded layer semantics) |
| `render/MapProjection` (84) | `worldToScreen`, `screenToWorld`, tile bounds | — | **L** | **copy** |
| `render/WorldMapOverlayRenderer` (159) | Atomic snapshot facade, `View` record, command cache (2 entries), world-border fit, hit test | `LayerRenderer` | **L** | **copy** (border layer id → `dynmap-worldborder`) |
| `render/IconTextureRegistry` (146) | Bounded icon upload queue, status machine `REQUESTED→QUEUED→READY/FAILED`, generation invalidation | `IconResourceLoader`, `IconTextureBackend` | **L** | **copy** |
| `render/MinecraftTextureBackend` (36) + `MinecraftNativeTextureUploader` (65) | ARGB→`NativeImage`→registered texture; destroy by handle | `TextureManager` | **H** (26.2 API) | **rewrite** |
| `render/PngTileDecoder` (117) | ImageIO probe → dimension equality with `tile_size`, pixel-budget, `PixelDecodedTile` | `TileDecoder` | **M** | **adapt** (expected size from `TileScheme.tilePixelSize`) |
| `render/{SpatialIndex, PolygonRenderCache, PolygonFillPlanner, PolygonScanlineRasterizer, ScreenLineRasterizer, ScaledStroke, ScaledIconGeometry, CircleRectangleClipper, TextureRenderPlan, ColoredCommandRenderPlanner, Bounds, MapPoint2D, ScreenPoint, WorldViewport, MapProjection, TileKey, ParentFallback, GpuTileRegion, RequestContext, TileRefreshPolicy, TileRendererLimits, TileZoomSelector, TileValidators, TileFetchResult}` | Pure geometry/planning/value types | — | **L** | **copy** (only layer-id heuristics and `TileScheme` types) |
| `render/BatchedColoredQuadGuiElementRenderState` (66) | 1.21.8 GUI element: `SimpleGuiElementRenderState` + `setupVertices(VertexConsumer,float)` | 26.2 API | **H** | **rewrite** for `GuiElementRenderState` |
| `render/WorldMapSessionSlot` (59) | Atomic install/update/invalidate/close | session | **L** | **copy** |
| `render/WorldMapInputRouting` (25) | Press routing: selection may update, Xaero keeps drag ownership | overlay | **L** | **copy** |

### 1.8 `gui/*`

| Class (lines) | Responsibility | Diff | Rec |
|---|---|---|---|
| `gui/MapToolbar` (37) | Pure state: three booleans, `Panel {NONE,LAYERS,SEARCH,PLAYERS,FAVORITES}`, owns `LayerPanel` + `DetailPopup`, `escape()` | **L** | **copy** (rename panels, add "wiki" panel) |
| `gui/WorldMapUiController` (116) | **All drawing and hit-testing** of the top bar, side panel, detail popup, hover tooltip; key/char/scroll routing; pending `locate` and `fit` requests | **H** | **rewrite** (26.2 API + redesign) with the same interaction contract (§4) |
| `gui/LayerPanel` (22) | `LinkedHashSet<String> hidden` + static `LAYERS` list of 7 squaremap ids | **M** (ids) | **adapt** (`DynmapLayerCatalog` built from `sets`) |
| `gui/DetailPopup` (55) | Page state machine, scroll clamp, line composition per page | **M** | **adapt** (pages: 概览 / wiki / 原始 JSON) |
| `gui/SearchOverlay` (20) | Query buffer (≤64 chars, ISO-control rejected), selection, top-10 results | **L** | **copy** |
| `gui/FavoritesOverlay` (18) | Wrapper over `FavoritesStore` | **L** | **copy** |
| `gui/OnlinePlayersOverlay` (22) | Rows filtered to `minecraft_overworld`, status text | **L** | **adapt** (world key from config) |
| `gui/SimmcMapConfigScreen` (58) | 4 buttons + done; toggles persisted on close | **M** | **rewrite** (new option set; 26.2 `Screen` API) |
| `gui/SimmcMapModMenuIntegration` (8) | ModMenu factory | **L** | **copy** |

### 1.9 `integration/*`, `mixin/*`, `search/*`, `command/*`

| Class (lines) | Responsibility | Diff | Rec |
|---|---|---|---|
| `integration/XaeroCompatibility` (40) | Fail-closed `AtomicBoolean`, one-time chat warning | **L** | **copy** (chat API swap) |
| `integration/DimensionVisibility` (13) | Visible iff viewed dimension == `World.OVERWORLD` | **L** | **adapt** (`ResourceKey<Level>`; multi-dimension config) |
| `integration/XaeroScaleMath` (36) | `desiredUserScale = viewScale*screenScale/framebufferMultiplier`; `renderScale = userScale*framebufferMultiplier`; `viewScale = renderScale/screenScale`; floor 0.0625 | **L** | **copy** |
| `integration/XaeroZoomDecision` (23) | `fit(...)` / `clamp(...)` producing `{userScale,destScale,renderScale,clearAnimation}` | **L** | **copy** |
| `integration/XaeroWaypointBridge` (99) | Creates a real Xaero waypoint (AQUA/NORMAL), saves world, rolls back on IO failure | **L** | **copy** (26.2 `Waypoint` ctor identical: `(x,y,z,name,initials,WaypointColor,WaypointPurpose,boolean temp,boolean yIncluded)`) |
| `mixin/MixinGuiMap` (203) | 8 injections into `GuiMap` (surface, UI pass, click, key, char, scroll, removed, zoom floor) | **H** | **rewrite** (new anchors, new method names) |
| `mixin/MixinMinimapModuleRenderer` (24) | One injection before `renderOutsidePip` | **L** | **adapt** (new descriptor) |
| `search/SearchIndex` (213) | Stable-keyed index, layer priority, substring match with prefix/exact ranking | **M** (layer ids) | **adapt** |
| `search/FavoritesStore` (87) | Insertion-ordered stable keys, rebind on snapshot change | **L** | **copy** |
| `command/SimmcMapCommand` (41) | `/simmcmap refresh|toggle|background|minimap|cache|settings` | **L** | **adapt** (`/riamap …`) |

---

## 2. Exact rendering math

### 2.1 The view record and projection

`WorldMapOverlayRenderer.View` (`render/WorldMapOverlayRenderer.java:19-39`):

```java
public record View(double centerX, double centerZ, double scale, double width, double height)
Bounds worldBounds()  = (cx - w/(2s), cz - h/(2s), cx + w/(2s), cz + h/(2s))      // :27-30
ScreenPoint worldToScreen(x,z) = MapProjection.worldToScreen(x, z, cx, cz, s, w, h) // :32-34
MapPoint2D screenToWorld(sx,sy)= MapProjection.screenToWorld(...)                   // :36-38
```

`MapProjection` (`render/MapProjection.java:34-54`):

```java
screenX = (worldX - centerX) * scale + viewportWidth  / 2.0
screenY = (worldZ - centerZ) * scale + viewportHeight / 2.0

worldX  = (screenX - viewportWidth  / 2.0) / scale + centerX
worldZ  = (screenY - viewportHeight / 2.0) / scale + centerZ
```

`scale` = **GUI pixels per world block**; `width/height` = **GUI-scaled window size**. Z maps to Y without sign flip — this matches Xaero's own element projection: `reference/xaero-wm-src/xaero/map/render/element/ElementReader.java:114`:

```java
double zOnScreen = (this.getRenderZ(element, context, partialTicks) / rendererDimDiv - cameraZ) * scale + height / 2;
```

and the X coordinate uses the identical form one line above. All projection inputs are validated (`:56-71`); non-finite or non-positive scale throws rather than drawing garbage — keep that.

### 2.2 Xaero view → `View` (the mixin side)

`mixin/MixinGuiMap.java:160-172`:

```java
int width  = client.getWindow().getScaledWidth();     // 26.2: getGuiScaledWidth()
int height = client.getWindow().getScaledHeight();    // 26.2: getGuiScaledHeight()
double mapScale = XaeroScaleMath.viewScale(scale, screenFactor());  // scale / screenScale
return new WorldMapOverlayRenderer.View(cameraX, cameraZ, mapScale, width, height);
```

`screenFactor()` = `screenScale` if finite and > 0 else 1.0 (`:170-172`). `scale` is Xaero's *framebuffer* pixels-per-block: `GuiMap.java:989-990` sets `scale = userScale * getScaleMultiplier(min(window.getWidth(), window.getHeight()))`, and the map FBO is blitted with `pose().scale(1/screenScale)` (`GuiMap.java:946-968`). Hence GUI px per block = `scale / screenScale`. Verified in 1.47.2: fields `cameraX, cameraZ, scale, userScale, static destScale, screenScale` and `private double getScaleMultiplier(int)` still exist (`javap -p libs/xaeroworldmap-fabric-26.2-1.47.2.jar xaero.map.gui.GuiMap`).

`XaeroScaleMath` (`integration/XaeroScaleMath.java:9-31`):

```java
desiredUserScale(fittedViewScale, screenScale, framebufferMultiplier)
        = fittedViewScale * screenScale / framebufferMultiplier
renderScale(userScale, framebufferMultiplier) = userScale * framebufferMultiplier
viewScale(renderScale, screenScale)           = renderScale / screenScale
NATIVE_USER_FLOOR = 0.0625
```

### 2.3 Tile zoom selection

Call chain: `WorldMapRenderSession.render` → `tiles.requestViewport(viewport, view.scale(), context)` (`WorldMapTileSource`, `:206`) → `SquaremapTileRenderer.requestViewport` (`:206-259`) → `TileZoomSelector.initial/stabilize`. The session itself never picks a zoom; it only consumes the `visible` list, which is why the homogeneity assumption in §0.1 #5 matters.

`model/SquaremapWorldSettings.signature() = tileSize + "-" + minZoom + "-" + maxZoom` (`:48-50`) — the cache namespace changes whenever these change.

`render/SquaremapTileRenderer.java:952-956`:

```java
tileWorldSpan(settings, serverZoom) = Math.scalb((double) settings.tileSize(), settings.maxZoom() - serverZoom)
                                    = tileSize * 2^(maxZoom - serverZoom)
```

`render/TileZoomSelector.java:12-45`:

```java
baseBoundary(settings, upperZoom) = Math.scalb(1.0, upperZoom - settings.maxZoom() - 1)
                                  = 2^(upperZoom - maxZoom - 1)
initial:   zoom = minZoom; while (zoom < maxZoom && worldScale > baseBoundary(zoom+1)) zoom++;
stabilize: while (zoom < maxZoom && worldScale > baseBoundary(zoom+1) * 1.08) zoom++;
           while (zoom > minZoom && worldScale < baseBoundary(zoom)   / 1.08) zoom--;
HYSTERESIS = 1.08
```

Derivation: `baseBoundary(z) = 2^(z-maxZoom-1) = (tileSize/2) / tileWorldSpan(z)` because `tileWorldSpan(z) = tileSize·2^(maxZoom-z)`. So the selection rule is exactly:

> choose the largest `z` with `tileWorldSpan(z) · viewScale > tileSize/2`; for `z < maxZoom` this also implies `≤ tileSize`, i.e. the tile is drawn between half and full native resolution (at most 2× *downscale*, never upscale). Once clamped at `maxZoom`, deeper zoom levels upscale the max-zoom tiles proportionally. Require `viewScale > 1.08 · boundary` to zoom in and `< boundary / 1.08` to zoom out.

Sanity check with the SIMMC server (`fixtures/settings.json`: `tile_size 256`, `zoom.max 9`): at `viewScale = 1 px/block` the loop climbs because `1 > baseBoundary(z+1)` for every `z+1 ≤ 9` (the largest threshold is `baseBoundary(9) = 2^-1 = 0.5`) and stops at `maxZoom = 9`; `tileWorldSpan(9) = 256` blocks ⇒ 256 px on screen = `tileSize` ⇒ 1:1. Exactly the intent.

Two consumers:
* `requestViewport` uses `TileZoomSelector.initial` only on the first frame, then `stabilize` (`SquaremapTileRenderer.java:212-215`).
* `maxViewZoom(settings) = maxZoom + extraZoom` (`:947-950`) is exposed but **not** used for tile requests; `extraZoom` is server-side supersampling only.

Pitfall: `TileZoomSelector.stabilize` throws if `previousZoom` is outside `[minZoom,maxZoom]` — after a `settings.json` change with a smaller `maxZoom`, the renderer must reset `requestedZoom = UNSET_ZOOM` (it does, via `clearTransitionState(false)` in `updateNamespace`, `:856-862`).

### 2.4 Visible tile enumeration (center-out rings)

`render/SquaremapTileRenderer.java:970-1012`. Given `WorldViewport(left, top, right, bottom, centerX, centerZ)`:

```java
span  = tileWorldSpan(settings, zoom)
minX = floor(vp.left/span); maxX = floor(vp.right/span)
minZ = floor(vp.top /span); maxZ = floor(vp.bottom/span)
cx   = floor(vp.centerX/span); cz = floor(vp.centerZ/span)
maxRadius = max(|minX-cx|, |maxX-cx|, |minZ-cz|, |maxZ-cz|)

for radius in 0..maxRadius, while result.size() < limit:
    ring = all (x,z) in the Chebyshev shell radius around (cx,cz) that lie inside [minX..maxX]×[minZ..maxZ]
    ring.sort(by squaredDistance(x,z,cx,cz), then z, then x)
    append until limit
limit = min(requestedLimit, MAX_VISIBLE_TILES = 128)
```

Guarantees: (a) nearest-first ordering (upload/LRU priority), (b) deterministic tie-break, (c) hard cap 128 tiles/frame. `TileKey` ints are bounded by `floorTile` (`:1037-1043`) which throws outside `int` range — do not "fix" this silently; the throw is what keeps the index and GPU cache in range.

### 2.5 Tile screen rect

`render/WorldMapRenderSession.java:97-116`:

```java
Bounds bounds  = view.worldBounds();
WorldViewport vp = new WorldViewport(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ(),
                                     view.centerX(), view.centerZ());          // :98-99
List<TileKey> visible = tiles.requestViewport(vp, view.scale(), context);      // :100
tiles.drainUploads(tileUploadBudget);                                          // :101
iconTextures.drainUploads(iconUploadBudget);                                   // :102
double span = SquaremapTileRenderer.tileWorldSpan(
        session.settings(), visible.isEmpty() ? session.settings().minZoom() : visible.getFirst().zoom()); // :103-104
for (TileKey key : visible) {
    Optional<GpuTileRegion> texture = tiles.gpuHandleOrParent(key);            // :106
    if (texture.isEmpty()) continue;
    double worldLeft = key.x() * span, worldTop = key.z() * span;              // :108-109
    ScreenPoint tl = view.worldToScreen(worldLeft,        worldTop);           // :110
    ScreenPoint br = view.worldToScreen(worldLeft + span, worldTop + span);    // :111
    surface.drawTile(new TileDraw(texture.get(), tl.x(), tl.y(), br.x(), br.y())); // :112-113
}
surface.drawMarkers(overlay.commands(view), iconTextures::resolve);            // :115
```

So: `screenRect = [ (x·span - cx)·s + w/2 , (z·span - cz)·s + h/2 ] × [ + span·s ]`. Tiles are drawn **before** markers, in centre-out ring order; because later draws land on top, outer tiles overdraw inner ones along shared edges, and the floor/ceil snapping below then hides the seam.

Snapping to device pixels — `render/TextureRenderPlan.java:10-23`:

```java
x1 = floor(min(left,right)); y1 = floor(min(top,bottom));
x2 = ceil (max(left,right)); y2 = ceil (max(top,bottom));
if (x2 <= x1 || y2 <= y1) → empty;  UVs unchanged for the full-tile path
```

floor/ceil (not round) deliberately overlaps neighbours by ≤1 px to hide sampling seams; keep it.

### 2.6 Parent fallback (zoomed-in before the child tile arrives)

`render/SquaremapTileRenderer.java:322-333` + `:1014-1029`:

```java
gpuHandleOrParent(key):
  exact = gpuTextures.get(key); if present → GpuTileRegion.full(key, handle)  // u0,v0,u1,v1 = 0,0,1,1
  for (zoom = key.zoom()-1; zoom >= settings.minZoom(); zoom--):
      fallback = parentFallback(key, zoom, settings.tileSize())
      if gpu contains fallback.key → GpuTileRegion(fallback.key, handle, u0,v0,u1,v1)

parentFallback(child, parentZoom, tileSize):
  levels = child.zoom - parentZoom                       // 1..30
  factor = 1 << levels
  u0 = floorMod(child.x, factor) / factor
  v0 = floorMod(child.z, factor) / factor
  key = TileKey(parentZoom, floorDiv(child.x,factor), floorDiv(child.z,factor))
  return (key, u0, v0, u0 + 1/factor, v0 + 1/factor)
```

`GpuTileRegion` validates `0 ≤ u0 < u1 ≤ 1`, `0 ≤ v0 < v1 ≤ 1` (`:5-15`). The UV convention is **normalized** and matches 26.2's `BlitRenderState` u/v (see §6.2).

### 2.7 Off-thread loading → client-thread upload

Producer side (`load`, `:394-431`), on the tile executor:

1. re-check `closed`/generation; if `zoom ≤ OVERVIEW_PIN_ZOOM(=2)` pin the key in the trim-visible pin set (`:397`, `:809-816`);
2. `diskCache.getEntry(key)` → decode; a decode failure removes the disk entry (`:398-404`);
3. else `source.fetch(key)` (`TileFetchResult`); non-FOUND ⇒ `recordMissingFailure` and return;
4. decode, re-check generation, `diskCache.putEntry` (best-effort), then `publishLoaded` → `offerCompleted` (bounded by `maxCompletedUploads`, else 1 s retry cooldown) (`:569-579`, `:658-675`);
5. `finally`: remove from `missingInflight`/`inflight`, `pumpRevalidations()`.

Consumer side (`drainUploads`, `:272-309`), client thread only:

```java
while (uploaded < maxUploads) {
  tile = completed.pollFirst(); if (tile == null) break;
  if (stale generation / stale viewportGeneration / wrong namespace) continue;   // drop
  if (!gpuTextures.containsKey(key) && !makeGpuSpaceForNew()) { failedAt.put(key, now); continue; }
  handle = textureBackend.upload(key, tile.image());
  previous = gpuTextures.put(key, handle);
  if (previous != null) retireReplacedHandle(key, previous, handle);
  finally tile.image().close();
}
```

Upload budget per frame is a constructor argument: `new WorldMapRenderSession(tiles, icons, registry, 4, 2)` in `SimmcMapClient.java:114` ⇒ ≤4 tiles + ≤2 icons per frame.

### 2.8 GPU residency policy

* `gpuTextures` is an access-ordered `LinkedHashMap` (`:59`) — reads in `gpuHandle` reorder it (`:316-320`).
* `protectedGpuKeys` = currently displayed tiles **and their parent fallbacks** (`:696-713`); victims are chosen in two passes: (1) unprotected & un-pinned & not current stage target, (2) anything except protected/stage targets (`:728-748`).
* Pins: `zoom ≤ 2` always pinned; explicit pins via `pin(keys)`; `PinPersistence` flushes the pin set to the disk index on a 1-slot executor with a fallback executor and a `dirty`/`workerOutstanding` state machine (`:1064-1176`).
* Failed destroys are counted (`failedDestroySlots`) and subtracted from the budget so the cache cannot grow past `maxGpuTextures` while handles leak (`:692-694`, `:801-803`).
* Stage transition: a zoom change is committed only when **all** target tiles are already GPU-resident (`allExactGpuResident`, `:235-241`), otherwise the current zoom keeps drawing — this is what prevents zoom flicker.

### 2.9 Minimap plan and circular clipping

`render/MinimapOverlayRenderer.java:9-51`:

```java
BASE_VISIBLE_BLOCKS = 128.0;          DEFAULT_BACKGROUND_ENABLED = false;

plan(playerX, playerZ, screenW, screenH, left, top, size, xaeroZoom, circular):
  safeZoom = isFinite(xaeroZoom) ? max(0.25, xaeroZoom) : 1.0
  scale    = size / (BASE_VISIBLE_BLOCKS * safeZoom)          // GUI px per block
  targetX  = left + size/2.0 ;  targetY = top + size/2.0       // minimap centre in GUI space
  centerX  = playerX - (targetX - screenW/2.0) / scale
  centerZ  = playerZ - (targetY - screenH/2.0) / scale
  view     = new View(centerX, centerZ, scale, screenW, screenH)
  return Plan(view, new Clip(left, top, size, circular), overlay.commands(view))
```

`Clip.contains` (`:16-23`): rectangle test, then `dx²+dy² ≤ r²` with `r = size/2`, using the clip's own centre — exact circle membership, no supersampling.

Tile clipping inside a circular minimap — `SimmcMapClient.drawTileClipped` (`:339-368`): for each 1-px row band (`bandHeight = circular ? 1 : (lastY-firstY)`), compute the circle half-width and clip the row to `[left+radius-half, left+radius+half]`, then `TextureRenderPlan.clippedTile(...)` interpolates UVs linearly (`:41-45`):

```java
u = u1 + (u2-u1) * (pos - origStart) / (origEnd - origStart)   // same for v
```

That is UV-correct sub-rect sampling; the CPU cost is one quad per row for circular mode (bounded by minimap size, ≤ 512).

Marker/line clipping on the circular minimap is done per *quad*: `ColoredCommandRenderPlanner.appendSegment` (`:122-153`) emits a single rectangle for axis-aligned strokes, but when `clip.circular()` it emits one 1×1 quad per texel passing `clip.contains(x,y)` (`:132-139`); diagonal strokes are sampled along the segment with `steps = ceil(max(|dx|,|dy|))` and dropped per sample (`:141-152`). Budget: `MAX_QUADS_PER_BATCH = 65 536` (`:11`), batches flushed at 65 536.

Density rules: `showIcon(distance,maxDistance)` and `showLabel(pixelsPerBlock >= 1.0)` (`:53-59`) — labels appear only at ≥1 px/block.

### 2.10 Marker pipeline (prepare → commands → quads)

1. `LayerRenderer.prepare(snapshot)` (`:66-102`): order layers by `zIndex`, then `order`, then snapshot position; per marker compute `Bounds`, `PolygonRenderCache` (3 LODs), and icon `maximumReach`; build `SpatialIndex` with `INDEX_CELL_SIZE = 2048.0`.
2. `LayerRenderer.commands(prepared, hidden, view)` (`:104-155`): viewport cull with `expandedBounds(viewport, maxIconReach/scale)`; sort candidates by `drawOrdinal`; LOD by scale: `<0.05 COARSE`, `<0.20 MEDIUM`, else `FINE` (`:250-253`); emit `PolygonCommand` (rings projected), `PolylineCommand` (stroke alpha/width via `ScaledStroke`), `IconCommand` (`ScaledIconGeometry`).
3. `ScaledStroke.plan` (`:15-21`): `width = weight*scale`; if `<1 px`, keep 1 px and scale alpha by the width fraction.
4. `ScaledIconGeometry.plan` (`:20-47`): factor = `clamp(viewScale, min(2, 2/smallerSide), 2)` only for layers `transport_gateways` and `religion` (`:61-64`); anchor offset in world units times factor; reject non-rasterizable coordinates.
5. `ColoredCommandRenderPlanner.plan(commands, screenW, screenH, clip)` (`:60-73`): 2-entry cache keyed by command-list identity + screen + clip; polygons → scanline fill rectangles + stroked ring segments; icons become *barriers* that flush the current coloured batch (`:84-87`).
6. `TextureRenderPlan.icon` (`:48-58`): icon raster is 1:1 (`sourceWidth == width`), so the 26.2 `blit(pipeline, id, x, y, u, v, w, h, texW, texH)` overload is enough (see §6.2).

---

## 3. Threading and lifecycle

### 3.1 Thread inventory (reference)

| Thread / pool | Created at | Size | Purpose |
|---|---|---|---|
| Client (render) thread | — | 1 | all GPU upload/destroy, all render planning, all GUI/input |
| `simmc-refresh-scheduler` | `SimmcMapClient.java:78` | 1 scheduled | marker/player timers |
| `simmc-refresh-parser` | `:79` | 2 | JSON parse + publish (`thenAcceptAsync(..., executor)`) |
| `simmc-tile` | `:104` | 8 | disk read, HTTP fetch, PNG decode, revalidate |
| `simmc-tile-pin-persistence` (+ fallback) | `SquaremapTileRenderer.java:1055-1062` | 1 + 1, queue 1 | flush pin set to `.tile-index` |
| `simmc-http-body-N` | `SquaremapHttpClient.java:57-59` | 2, queue 32 | bounded body read |
| `simmc-http-timeout-` | `:60-61` | 1 scheduled | per-request deadline |
| `simmc-icon-work-N` | `IconResourceLoader.java:51-57` | 2, queue 32, core timeout 1 s | icon fetch/decode |

All are daemon threads. Executors are created per connection and `shutdownNow()`-ed in `stopRuntime` (`SimmcMapClient.java:129-139`).

### 3.2 Refresh timers

`network/RefreshCoordinator.java`:

```java
MARKER_CADENCE  = 15 s        // :31
PLAYER_CADENCE  = 2 s         // :32
PLAYER_STALE    = 15 s        // :33
MAX_BACKOFF     = 60 s        // :34

backoff(failures) = min(60, 2^min(6, max(0, failures-1))) seconds, jittered by ±20%
                    (jitter sampled in [-1,1] from an injected DoubleSupplier)   // :331-335
```

Semantics worth preserving:

* **Coalescing**: `markerInflight`/`playerInflight` are `AtomicReference<CompletableFuture<Void>>`; a second call returns the *same* future (`:175-217`).
* **Generation guards**: `markerScheduleGeneration`, `playerScheduleGeneration`, `schedulingRunGeneration` make cancellations race-free; a stale timer that fires does nothing (`:405-433`).
* **Conditional fetch**: settings+markers are fetched in parallel and only applied when **both** are `SUCCESS`/`NOT_MODIFIED` (`:241-267`); `304` keeps the previous raw body.
* **Player privacy**: after 3 consecutive failures *or* 15 s without success, the list is emptied and `playersAvailable=false` (`:306-319`).
* **Restore**: `restoreFromDisk()` accepts players only if `playersAvailable && lastSuccess ≤ 15 s ago`, else publishes an empty list (`:93-120`).
* **Persist only when complete**: `persistIfComplete` requires all three raw payloads non-null (`:321-329`).

### 3.3 Disk cache atomicity

`cache/AtomicFiles.write` (`:17-37`): create parent → temp `.<name>.<uuid>.tmp` in the *same* directory → `FileChannel` write loop → `force(true)` → `ATOMIC_MOVE` + `REPLACE_EXISTING`, fallback plain move on `AtomicMoveNotSupportedException`, `deleteIfExists(temp)` in `finally`.

`TileDiskCache.publishLocked` (`:199-229`) adds an ordering rule:

> **index first, then file.** A crash between the two over-counts the cache (conservative) but never orphans a file that is not accounted for. A failed file write rolls the index entry back and re-writes the index.

Corruption handling: `read()` verifies MAGIC, version, key string equality, SHA-256 of the PNG, PNG validity, and that no trailing bytes exist (`:422-453`); any mismatch ⇒ `AtomicFiles.quarantine(path)` (rename to `<name>.corrupt-<epoch>-<uuid>`) and forget the index entry (`:126-133`). `SnapshotDiskCache.load` quarantines on any `IOException`/`RuntimeException` (`:61-64`). Cache size is re-enforced at startup (`trimLocked`), and eviction sorts by `(lastAccess, name)` and refuses pinned keys on the first pass (`:372-420`).

### 3.4 GPU invalidation on disconnect

`SimmcMapClient`:

```java
ClientPlayConnectionEvents.DISCONNECT → stopRuntime()                        // :68
ClientLifecycleEvents.CLIENT_STOPPING → stopRuntime()                        // :69
stopRuntime(): RUNTIME.getAndSet(null); closeWorldMapSession();              // :129-139
               coordinator.close(); scheduler.shutdownNow(); parser.shutdownNow();
               http.close(); publishOnlinePlayers(empty); publishWorldMapSnapshot(empty);
               saveUserSettings();
closeWorldMapSession() → WORLD_MAP_SESSION.close() → session.close()          // :178-180
  → iconTextures.close() → iconLoader.close() → tiles.close()                 // WorldMapRenderSession:137-149
tiles.close() → detach + destroy every GPU handle, close pending decoded images, clear pins
```

`invalidateWorldMapGpuResources()` (`:174-176`) exists separately for *texture reloads* (`F3+T`): it destroys handles and clears transition state but **keeps** `requestedZoom` (`clearTransitionState(true)`, `:856-862`) so the view does not re-derive its LOD.

### 3.5 Session slot semantics

`render/WorldMapSessionSlot.java`:

| Operation | Behaviour |
|---|---|
| `install(session, input)` (`:13-18`) | `session.accept(input)` **before** publishing; previous session closed after the swap; synchronized |
| `update(input)` (`:20-25`) | no-op `false` if no session; otherwise `accept` (throws if profile identity changed) |
| `updateSnapshot(snapshot)` (`:27-35`) | re-`accept`s with the active profile/settings + new snapshot — this is how snapshots reach the session without touching URLs |
| `invalidateGpuResources`, `revalidateCurrentViewport`, `close` | forwarders |

`WorldMapRenderSession.accept` (`:69-84`) does the real work: reject profile change; recompute the icon key set; `tiles.updateNamespace(profileId, settings)`; invalidate icon textures only if the icon key set changed; `overlay.acceptSnapshot`; publish `active`; then `request` every missing icon. `SimmcMapClient.publishRuntime` (`:97-127`) implements the "install once, then update" dance, comparing `snapshot != lastSnapshot` / `settings != lastSettings` by identity, and only creating the tile executor on first install.

### 3.6 Pitfalls to preserve (do not "simplify" these away)

1. **Client-thread assertion**: `requireClientThread()` guards `requestViewport`, `drainUploads`, `gpuHandle`, `updateNamespace`, `pin`, `invalidateGpuResources`, `close`. Deleting it will produce random GL crashes on F3+T / world switch.
2. **Generation counters before and after I/O**: every async path re-checks `generation`/`viewportGeneration` after the blocking call and *closes the decoded image* on mismatch (`:413-416`, `:527-530`, `:572-575`). Without the close you leak direct `BufferedImage`/native memory.
3. **Bounded queues with explicit reject policy**: completed-upload queue overflow sets a 1 s `retryNotBefore` rather than dropping silently (`:665-671`); icon queue overflow marks the icon `FAILED` (`IconTextureRegistry.java:76-86`).
4. **Pin persistence is coalesced, not per-pin**: `PinPersistence.request()` sets `dirty` and submits at most one worker (`:1081-1117`). Writing the index on every pin would stutter the client thread.
5. **`stopRuntime` must be idempotent and must publish empty state**: it is called from JOIN (before a new runtime), DISCONNECT, CLIENT_STOPPING and on init failure (`:73-95`).
6. **Config save is striped-locked and atomic** (`SimmcMapConfig.java:171-214`); the GUI calls `saveUserSettings()` on every toggle and on screen close.
7. **Fail-closed wrapper**: every mixin callback wraps its body in `try { … } catch (Throwable) { XaeroCompatibility.disable(...) }` (`MixinGuiMap.java:58-67, 73-78`). A half-broken overlay must never crash the game.
8. **`clearWorldMapScreenState`** runs on `removed()` and resets selection, popup, panel, and full-world zoom (`:324-329`).
9. **Do not hold the AWT `BufferedImage` after upload** — `MinecraftTextureBackend.upload` copies into `NativeImage` and the caller closes it immediately (`SquaremapTileRenderer.java:305`).
10. **`selectedTiles`/`SELECTED` is advisory only**: `WorldMapInputRouting.route` always returns `consume=false` for button 0 so Xaero keeps drag-vs-click ownership (`:14-20`). Preserve or panning breaks.

---

## 4. UI: what is drawn, where, and how it is hit-tested

> Correction to the brief: `MapToolbar` (37 lines) is **state only**; all painting and hit-testing is in `WorldMapUiController` (116 lines). `LayerPanel`, `DetailPopup`, `SearchOverlay`, `FavoritesOverlay`, `OnlinePlayersOverlay` are *models* (16–55 lines each) with no Minecraft imports. Redesign the painting; keep the models and the contract below.

### 4.1 Top bar

`gui/WorldMapUiController.java:21-23`:

```java
X = 6; TOP = 6; BUTTON_H = 20; PANEL_TOP = 31; PANEL_W = 230;
BUTTONS = {"地图","背景","图层","搜索","收藏","在线玩家","刷新","全图"};
WIDTHS  = { 42,    42,   42,   42,   42,   66,      42,   42 };
```

Layout loop (`:46`): `x` starts at 6, each button is `[x, TOP, x+WIDTHS[i], TOP+BUTTON_H]`, then `x += WIDTHS[i] + 3`. Sum of widths = 360, plus 7 gaps × 3 = **381 px** total at any GUI scale (GUI-scaled pixels).

Colours / typography:

| Element | ARGB | Notes |
|---|---|---|
| Active button fill | `0xCC2E7D32` | Material green 800 @ 80 % |
| Inactive button fill | `0xCC202020` | @ 80 % |
| Button label | `0xFFFFFFFF` | drawn at `x+5, TOP+6`, no shadow (`false`) |
| Panel background | `0xE0101010` | `[X, PANEL_TOP] … [X+PANEL_W, min(guiHeight-8, 280)]` |
| Panel header / accent | `0xFFFFFF80` | search prompt, "在线玩家", "收藏" |
| Panel row text | `0xFFFFFFFF` | 18 px row pitch (20 px for layer rows) |
| Disabled row text | `0xFFAAAAAA` | non-navigable search/favorite entries |
| Hover tooltip bg | `0xE0000000` | `[mouseX+8, mouseY+8] … [+w, +24]`, text at `+13,+12` |
| Detail popup bg | `0xF0101010` | |
| Detail active tab | `0xFFFFFF80`, inactive `0xFFFFFFFF` | |
| Detail action row | `0xFF80D8FF` | light blue, 4 actions in one line |

Active-state mapping (`:51`): index 0 ↔ `worldMapEnabled`, 1 ↔ `worldBackgroundEnabled`, 2/3/4/5 ↔ `openPanel()==LAYERS/SEARCH/FAVORITES/PLAYERS`; 6 (刷新) and 7 (全图) are momentary.

### 4.2 Panels (`:52`)

* **LAYERS**: 7 rows of `"☑ name"` / `"☐ name"` at 20 px pitch starting `PANEL_TOP+8`.
* **SEARCH**: header `"搜索：" + query + "_"`, then up to 10 results at 18 px.
* **PLAYERS**: header `"在线玩家"` or `"在线名单暂不可用"`, then `name + " · " + status` rows.
* **FAVORITES**: header `"收藏"`, then display names, `"该地点当前不可用"` when the stable key no longer resolves.

Click rows (`:58-77`): any left/right click inside `[X, PANEL_W] × [PANEL_TOP, …]` is consumed; `row = (int)((mouseY - PANEL_TOP - 8) / (LAYERS ? 20 : 18))`; for non-layer panels `row>0` maps to `results[row-1]` because row 0 is the header. Left click = primary action, right click = open detail (search/favorites) or create waypoint (players).

### 4.3 Detail popup (`:53`, `:81-107`, `gui/DetailPopup.java`)

```
w = min(520, guiWidth - 40);  h = min(340, guiHeight - 50)
left = (guiWidth - w)/2;      top = (guiHeight - h)/2
tabs: x = left + 12; for each page: draw title, advance x += width(title) + 18
lines: capacity = max(1, (h - 78)/14); first line at top + 38, pitch 14
action row: y = top + h - 24, single string "复制坐标  收藏  定位  创建路点"
```

Hit-test (`:81-107`), evaluated in this order (all inside the popup return `true`, i.e. the popup swallows clicks):

1. Outside the rect ⇒ `false` (falls through to marker hit-test).
2. `mouseY < top + 34` ⇒ tab strip: for each page the hit box is `[x, x + fontWidth(title) + 12)` and the cursor then advances by `+6`, reproducing the renderer's `width + 18` pitch — the 6 px gap between tabs is deliberately not clickable.
3. `mouseY ≥ top + h - 38` ⇒ action strip split into 4 equal cells: `action = min(3, max(0, (int)((mouseX-left)*4/w)))`; 0 = copy `"x, 64, z"` to clipboard, 1 = toggle favorite (only if `favoriteEligible`), 2 = locate, 3 = create waypoint.
4. Otherwise `true` (popup eats the click, no scrolling by click).

Pages (`DetailPopup.java:12-17`): `OVERVIEW("概览")`, `MEMBERS("成员")`, `NATION_AND_TERRITORIES("国家与领土")`, `RAW_DESCRIPTION("原始说明")`; page content composition `:34-51`; scroll clamp `:53`.

### 4.4 Input routing contract (must survive the redesign)

`SimmcMapClient`:

| Entry | Order |
|---|---|
| `onWorldMapClick(x,y,button,view)` (`:283-290`) | 1) `UI.click(...)` (toolbar → popup → panel → marker right-click) returns `true` ⇒ consumed. 2) else `WorldMapInputRouting.route` hit-tests markers and stores `SELECTED`, `consume` is always `false` for button 0. |
| `onWorldMapKey(key)` (`:296`) | ESC ⇒ `toolbar.escape()` (popup first, then panel); else only when SEARCH is open: BACKSPACE/UP/DOWN/ENTER. |
| `onWorldMapChar(c,mods)` (`:292-294`) | only when SEARCH is open; appends non-control chars, cap 64. |
| `onWorldMapScroll(vertical)` (`:297`) | only when the detail popup is open; `scroll(-1/+1)`. |

`MixinGuiMap` calls these at `HEAD` of `mouseClicked`/`keyPressed`/`charTyped`/`mouseScrolled` with `cancellable=true`, so a consumed event never reaches Xaero (`MixinGuiMap.java:81-142`). HOME is special-cased: it toggles world-border fit / full-world mode and drives Xaero's `cameraX/cameraZ/destScale/userScale/scale` directly (`:104-124`, `:184-201`).

### 4.5 Layer toggles and persistence

`gui/LayerPanel.java:9-21`: `hidden` is a `LinkedHashSet<String>` of *hidden* ids; `toggle(id)` flips membership; `hiddenLayerIds()` returns an immutable copy. Toggling calls `SimmcMapClient.saveUserSettings()` immediately (`WorldMapUiController.java:60-62`). At render time `renderWorldMapSurface` pushes `toolbar().layerPanel().hiddenLayerIds()` into the overlay before computing commands (`SimmcMapClient.java:185`), and the minimap path pushes `config.hiddenLayerIds()` (`:217`) — note the inconsistency: the minimap uses the *config* set, the world map uses the *live* set. Unify in the port.

Squaremap-specific and therefore replaced: the static `LAYERS` list (`squaremap-worldborder`, `essentials_warps`, `capitalareas`, `lands_world`, `transport_gateways`, `religion`, `war_regions`) and the matching priorities in `SearchIndex.LAYER_PRIORITY` (`search/SearchIndex.java:27-35`) and icon-scale list in `ScaledIconGeometry.maximumFactor` (`:61-64`).

### 4.6 Interaction model to preserve (redesign the visuals, not this)

1. One flat top bar, left-aligned, with toggles (map, background, minimap background) and panel openers (layers, search, favorites, players, refresh, fit).
2. Exactly one panel open at a time; clicking the opener again closes it (`MapToolbar.openPanel(panel)` toggles, `:33`).
3. ESC unwinds popup → panel → (Xaero handles closing the screen).
4. Left click = navigate/locate/toggle; right click on a marker = open the detail popup; right click in SEARCH/FAVORITES = detail; right click in PLAYERS = create waypoint.
5. Hovering a marker shows a one-line tooltip; while the popup is open, no hover tooltip.
6. `locate` and `fit` are deferred: `pendingLocation` / `fitRequested` are consumed by the next click/key handler in the mixin, which writes Xaero's camera fields (`:191-202`).
7. Favorites are stored as stable keys, survive snapshot changes, and render as "unavailable" when unresolved.

---

## 5. Configuration

### 5.1 Every option in the reference

`config/SimmcMapConfig.java` (all fields private, defaults at `:35-47`, clamps at `:137-149`):

| Field | Default | Clamp / validation | Notes |
|---|---|---|---|
| `customServerEnabled` | `false` | — | only meaningful with host+url |
| `customServerHost` | `""` | DNS label regex or IPv4, ≤253 chars, no `:`/`[]`, trailing dots stripped (`:234-264`) | compared case-insensitively against the join address |
| `customMapUrl` | `""` | `normalizeBaseUrl` (`:73-92`): http/https, host present, no userinfo/query/fragment, no `..`, safe authority (single colon + numeric port ≤65535, no IPv6) | trailing `/` stripped |
| `customWorldKey` | `minecraft_overworld` | `[A-Za-z0-9._-]+`, must contain alnum, no `..` (`:224-232`) | |
| `markerRefreshSeconds` | `15` | `[5, 300]` | **note:** the coordinator hard-codes 15 s (`RefreshCoordinator:31`); this config value is currently *not* wired into the cadence |
| `playerRefreshSeconds` | `2` | `[1, 30]` | same caveat |
| `tileDiskCacheMiB` | `512` | `[64, 4096]` | passed to `TileDiskCache(maxBytes, 8 MiB entry, 128 scan batch)` (`SimmcMapClient:106`) |
| `tileRevalidateSeconds` | `300` | `[30, 3600]` | `TileRefreshPolicy.standardSeconds(...)` → ttl |
| `favoriteKeys` | `[]` | trimmed, non-empty, deduped, order preserved (`:349-364`) | stable keys `layer:name:round(x):round(z)` |
| `worldMapEnabled` | `true` | — | whole overlay on/off |
| `worldMapBackgroundEnabled` | `true` | — | draw squaremap tiles on the world map |
| `minimapBackgroundEnabled` | `false` | — | draw tiles behind the minimap (markers always draw) |
| `hiddenLayerIds` | `[]` | `[a-z0-9_-]+`, distinct (`:366-371`) | |

Constants: `DEFAULT_SERVER_HOST = "play.simmc.cn"`, `DEFAULT_MAP_URL = "https://map.simmc.cn"`, `DEFAULT_WORLD_KEY = "minecraft_overworld"` (`:31-33`).

### 5.2 JSON schema and versioning

* File: `<gamedir>/config/simmcmap.json` (`SimmcMapClient.java:60`), pretty-printed Gson of the class itself — **no `version` field**, no schema validation beyond Gson + `sanitized()`.
* Load (`:56-71`): missing file ⇒ defaults; `IOException`/`JsonParseException` ⇒ defaults + `LOGGER.warn` (never throws, never quarantines).
* `sanitized()` (`:290-306`): re-applies every clamp by rebuilding from `defaults()`, then re-validates the custom-server triple; an invalid triple silently drops the custom server (all custom fields reset).
* Save (`:171-214`): striped lock on `targetPath.hashCode()` (64 stripes), temp file `simmc-<sanitized-name>-<rand>.tmp` in the config dir, `ATOMIC_MOVE` + `REPLACE_EXISTING`, fallback copy; failure ⇒ `IllegalStateException` (propagates to the caller; GUI/game keeps running).
* Save triggers: every toolbar toggle (`SimmcMapClient:279-281`), every layer toggle (`WorldMapUiController:61`), favorite add/remove (`:101`), config screen close (`SimmcMapConfigScreen:55`), and `stopRuntime` (`SimmcMapClient:138`).

### 5.3 Activation (`ServerActivationService` + `ConnectionProfile`)

`config/ServerActivationService.java:22-35`:

```java
resolveFor(serverAddress):
  host = parseHost(serverAddress)            // strip ":port" (single colon, numeric 1..65535), trim trailing '.', lowercase
  if host == "play.simmc.cn"      → DEFAULT_PROFILE = ("https://map.simmc.cn", "minecraft_overworld")
  if customServerEnabled && host == customServerHost → (customMapUrl, customWorldKey)
  else → empty (no overlay, no threads, no cache)
```

`parseHost` rejects: blank, multiple colons (IPv6), non-numeric port, out-of-range port, empty host. `isEnabledFor(address)` is just `resolveFor(...).isPresent()`.

`ConnectionProfile` is a 4-line record; its identity feeds `RuntimeState.profileId() = Integer.toHexString((baseUrl + '|' + worldKey).hashCode())` (`SimmcMapClient.java:147`) — this is the cache/GPU namespace.

### 5.4 Proposed RIA config (`config/ria-xaero-map.json`)

```json
{
  "version": 1,
  "server": {
    "activation": "auto",
    "hosts": ["play.ria.red", "ria.red"]
  },
  "backend": {
    "kind": "dynmap",
    "baseUrl": "https://map.ria.red",
    "tileUrlTemplate": "{base}/tiles/{world}/{map}/{zoom}_{x}_{z}.png",
    "markerUrlTemplate": "{base}/tiles/_markers_/marker_{world}.json",
    "playerUrlTemplate": "{base}/standalone/world/{world}.json",
    "configUrl": "{base}/standalone/dynmap_config.json",
    "userAgent": "RIA-Xaero-Map/1.0 (+https://wiki.ria.red)"
  },
  "worlds": {
    "zth":    { "worldKey": "zth",    "mapPrefix": "flat", "dimension": "minecraft:overworld", "displayName": "主世界", "tileScheme": { "tilePixels": 128, "baseBlocksPerTile": 128, "minZoom": 0, "maxZoom": 5 } },
    "naraku": { "worldKey": "naraku", "mapPrefix": "flat", "dimension": "minecraft:the_nether", "displayName": "奈落",  "tileScheme": { "tilePixels": 128, "baseBlocksPerTile": 128, "minZoom": 0, "maxZoom": 5 } },
    "houtu":  { "worldKey": "houtu",  "mapPrefix": "flat", "dimension": "ria:houtu",           "displayName": "后土",  "tileScheme": { "tilePixels": 128, "baseBlocksPerTile": 128, "minZoom": 0, "maxZoom": 5 } },
    "eden":   { "worldKey": "eden",   "mapPrefix": "flat", "dimension": "ria:eden",            "displayName": "伊甸",  "tileScheme": { "tilePixels": 128, "baseBlocksPerTile": 128, "minZoom": 0, "maxZoom": 5 } }
  },
  "wiki": {
    "baseUrl": "https://wiki.ria.red",
    "searchUrlTemplate": "{base}/rest.php/v1/search/page?q={query}&limit=10",
    "pageUrlTemplate": "{base}/wiki/{title}"
  },
  "refresh": {
    "markerSeconds": 30,
    "playerSeconds": 5,
    "tileRevalidateSeconds": 600,
    "idleDebounceMillis": 400,
    "markerBackoffMaxSeconds": 60
  },
  "cache": {
    "tileDiskCacheMiB": 512,
    "maxTileEntryBytes": 8388608,
    "snapshotMaxMiB": 24,
    "iconCacheEntries": 256,
    "tileScanBatch": 128
  },
  "render": {
    "maxGpuTiles": 256,
    "maxConcurrentLoads": 8,
    "maxCompletedUploads": 32,
    "tileUploadsPerFrame": 4,
    "iconUploadsPerFrame": 2,
    "minimapBaseVisibleBlocks": 128.0,
    "scaledIconLayers": ["transport", "religion"]
  },
  "overlay": {
    "worldMapEnabled": true,
    "worldBackgroundEnabled": true,
    "minimapBackgroundEnabled": false,
    "dimensionFilter": "active-world",
    "hiddenLayers": [],
    "favoriteKeys": []
  },
  "markers": {
    "clickBehavior": "detail",
    "rightClickBehavior": "detail",
    "showLabelsAtPixelsPerBlock": 1.0,
    "maxIconReachPixels": 4.0
  }
}
```

Key → purpose map (what the implementer must wire):

| Key | Replaces | Consumed by |
|---|---|---|
| `server.activation` | `customServerEnabled` semantics | `ServerActivationService` (`auto` = host allowlist, `always` = any server/single-player) |
| `server.hosts` | `DEFAULT_SERVER_HOST` + `customServerHost` | activation |
| `backend.*UrlTemplate` | `HttpSquaremapDataSource` hard-coded paths | `DynmapDataSource`; templates validated like `normalizeBaseUrl` |
| `worlds.<id>` | `ConnectionProfile(worldKey)` + `SquaremapWorldSettings` | `MapProfile`, `TileScheme`, layer/waypoint dimension gate |
| `wiki.*` | — (new) | detail popup "wiki" page, search fallback, `Util.getPlatform().openUri` |
| `refresh.*` | `markerRefreshSeconds`, `playerRefreshSeconds`, `tileRevalidateSeconds` | `RefreshCoordinator` cadences (wire them this time) + `TileRefreshPolicy` |
| `cache.*` | `tileDiskCacheMiB` (+ hard-coded 8 MiB / 128) | `TileDiskCache`, `SnapshotDiskCache` |
| `render.*` | hard-coded `TileRendererLimits(8,32,256,10_000)`, upload budgets `(4,2)`, `BASE_VISIBLE_BLOCKS` | `TileRenderer`, `WorldMapRenderSession`, `MinimapOverlayRenderer` |
| `overlay.*` | `worldMapEnabled`, `worldMapBackgroundEnabled`, `minimapBackgroundEnabled`, `hiddenLayerIds`, `favoriteKeys` | GUI + session |
| `markers.*` | `DetailPopup` right-click rule, `MinimapOverlayRenderer.showLabel`, `LayerRenderer.MIN_SCREEN_HIT_RADIUS` | GUI + renderer |

`version` handling: `0`/missing ⇒ treat as v1 and *rewrite on next save*; unknown > 1 ⇒ load defaults, keep a `.bak` of the original, log once. This is a deliberate improvement over the reference (which has no version at all).

### 5.5 Migration of existing user state

`favoriteKeys` are `layer:name:round(x):round(z)` (`SearchIndex.markerStableKey`, `:194-197`). Because Dynmap sets ids differ, write a one-shot migration that maps old squaremap layer ids → Dynmap set ids (`lands_world`→`towns`/`lands`, `capitalareas`→`capitals`, …) and drops keys it cannot map (the popup already renders unresolved favorites as "unavailable").

### 5.6 Dynmap backend facts the port must encode

From `MapLink` (`DynmapConnection.java`):

* Discovery order: (1) if the user gave a full update URL, use it; (2) `GET <base>/standalone/config.js` and parse `configuration:`, `update:`, `markers:`, `tiles:` (`:99-216`); (3) `GET <base>/up/configuration` (`:110`); (4) `GET <base>/standalone/dynmap_config.json` (`:126`).
* Config model: `{ updaterate: float, worlds: [ { name, maps: [ { compassview, prefix, scale } ] } ] }` (`DynmapConfiguration.java:29-40`); the first world is the default (`:227-228`).
* Player feed: `<base>/up/world/<world>/` or `<base>/standalone/world/<world>.json?` returning `{ players: [ { account, world, x, y, z } ] }` (`DynmapPlayerUpdate.java:32-41`); player avatar icons at `…/faces/32x32/<account>.png` (`DynmapConnection.java:249`).
* Marker feed: `tiles/_markers_/marker_<world>.json` returning `{ sets: { <setId>: { label, markers{}, areas{}, circles{} } } }` (`DynmapMarkerUpdate.java:33-67`); marker icons at `…/_markers_/<icon>.png` (`DynmapConnection.java:326`).
* Marker shapes: `Marker{ x,y,z,label,icon }`; `Area{ label, color, opacity, fillcolor, fillopacity, x[], z[] }` (2-point areas are a *rectangle*, >2 are a polygon — `:332-346`); `Circle{ x,y,z,xr,zr,color,opacity,fillcolor,fillopacity }` (tessellate to a 40-gon, `:362-370`). Dynmap also emits `lines` (`x[],y[],z[]`) — the port should map them to `PolylineMarker`; MapLink ignores them, so do not copy that omission.
* Unknown/extra fields must be tolerated; MapLink is written against a permissive POJO model and still works across Dynmap builds.

**Open item (must be verified against the live RIA map before Milestone 3):** the tile path/zoom convention (`tiles/<world>/<prefix>/<zoom>_<x>_<z>.png`, `MAP_SIZE` = 128 blocks, zoom 0 = coarsest or finest). Recipe: open the RIA map in a browser, note the `tiles/...` requests while panning/zooming at a known location, then pin `TileScheme` numbers in `dynmap_config.json` defaults. The `TileScheme` seam (§1.6) exists precisely so this cannot block Milestones 0–2.

---

## 6. 1.21.8 → 26.2 API migration list

All "new API" entries below were read out of the 26.2 deobf jars with `D:\java\bin\javap.exe` (signatures quoted verbatim), or out of `reference/xaero-*-src` / `libs/*.jar`.

### 6.1 Minecraft client GUI / render

| # | Area | 1.21.8 (Yarn) | 26.2 (official) | Note |
|---|---|---|---|---|
| 1 | render context | `net.minecraft.client.gui.DrawContext` | `net.minecraft.client.gui.GuiGraphicsExtractor` | class renamed; construct with `(Minecraft, GuiRenderState, int, int)` |
| 2 | draw callback | `render(DrawContext, int, int, float)` | `extractRenderState(GuiGraphicsExtractor, int, int, float)` | `Screen.extractRenderState` + `extractRenderStateWithTooltipAndSubtitles` |
| 3 | background | `renderBackground(ctx,int,int,float)` | `extractBackground(GuiGraphicsExtractor,int,int,float)` | |
| 4 | solid rect | `context.fill(x1,y1,x2,y2,argb)` | `fill(int,int,int,int,int)` | unchanged |
| 5 | text | `context.drawText(textRenderer, Text, x, y, color, shadow)` | `text(Font, Component, int, int, int, boolean)` | `Text`→`Component` |
| 6 | font | `client.textRenderer` | `client.font` (`public final Font font`) | |
| 7 | text width | `textRenderer.getWidth(text)` | `Font.width(String)` / `width(FormattedText)` | `int width(String)` |
| 8 | window size | `getScaledWindowWidth()/Height()` | `guiWidth()/guiHeight()` | |
| 9 | texture blit | `drawTexture(RenderPipelines.GUI_TEXTURED, id, x, y, u, v, w, h, texW, texH)` | `blit(RenderPipeline, Identifier, int, int, float, float, int, int, int, int)` | u,v are **texture pixels** (Xaero passes `0,37,…,32,32,256,256`) |
| 10 | textured quad with free UV | `drawTexturedQuad(id, x1,y1,x2,y2, u1,u2,v1,v2)` | **`xaero.lib.client.render.util.GuiRenderUtil.submitBlit(guiGraphics, pipeline, GpuTextureView, GpuSampler, int x, int y, int w, int h, float u0, float v0, float u1, float v1, int color)`** (XaeroLib 1.8.5) — the preferred path; otherwise `BlitRenderState(pipeline, TextureSetup, Matrix3x2fc, x0,y0,x1,y1, u0,u1,v0,v1, int color, ScreenRectangle scissor)` or `blit(GpuTextureView, GpuSampler, int x, int y, int w, int h, float u0, float v0, float u1, float v1)` | UVs are **normalized 0..1**; get `GpuTextureView`/`GpuSampler` from `AbstractTexture.getTextureView()/getSampler()`; `BlitRenderState` needs `TextureSetup.singleTexture(view, sampler)` |
| 11 | scissor | `enableScissor(l,t,r,b)` / `disableScissor()` | same | but custom `GuiElementRenderState` bypasses the extractor's private scissor stack — pass your own `ScreenRectangle` |
| 12 | push custom element | `context.state.addSimpleElement(new …)` | `Minecraft.getInstance().gameRenderer.gameRenderState().guiRenderState.addGuiElement(state)` | how Xaero submits its map FBO (`GuiMap.java:948-968`) |
| 13 | element interface | `SimpleGuiElementRenderState` + `setupVertices(VertexConsumer, float depth)` | `GuiElementRenderState` + `buildVertices(VertexConsumer)` + `pipeline()` + `textureSetup()` + `scissorArea()` + `bounds()` | `bounds()` comes from `ScreenArea` |
| 14 | rect type | `net.minecraft.client.gui.ScreenRect` | `net.minecraft.client.gui.navigation.ScreenRectangle` | `.transformEachVertex` → `transformAxisAligned`/`transformMaxBounds` |
| 15 | empty texture | `TextureSetup.empty()` | `TextureSetup.noTexture()` | |
| 16 | pose stack | `context.getMatrices()` (`MatrixStack`) | `context.pose()` (`Matrix3x2fStack`) | `pushMatrix()/popMatrix()/scale()` |
| 17 | 2D vertex | `consumer.vertex(pose, x, y, depth).color(argb)` | `consumer.addVertexWith2DPose(Matrix3x2fc, float, float).setColor(int)` | |
| 18 | pipelines | `RenderPipelines.GUI`, `GUI_TEXTURED` | same names | `GUI_TEXT`, `GUI_TEXT_HIGHLIGHT`, `GUI_INVERT`, `GUI_OPAQUE_TEXTURED_BACKGROUND` also present |
| 19 | deferred flush | `GuiRenderUtil.flushGUI()` / `DrawContext.drawDeferredElements()` | `xaero.lib.client.render.util.GuiRenderUtil.flushGUI()` still exists (XaeroLib); vanilla equivalent is `GuiGraphicsExtractor.extractDeferredElements(int,int,float)` — normally **not** needed for our own submissions | the old `xaero.map.render.util.GuiRenderUtil` is gone |
| 20 | matrices type | `org.joml.Matrix3x2f` | `Matrix3x2f` / `Matrix3x2fc` (read-only params) | |

### 6.2 Texture / image registration

| # | 1.21.8 | 26.2 | Note |
|---|---|---|---|
| 21 | `TextureManager.registerTexture(Identifier, AbstractTexture)` | `TextureManager.register(Identifier, AbstractTexture)` | also `registerAndLoad(id, ReloadableTexture)` |
| 22 | `TextureManager.destroyTexture(Identifier)` | `TextureManager.release(Identifier)` | |
| 23 | `new NativeImageBackedTexture(Supplier<String>, NativeImage)` | `new DynamicTexture(Supplier<String>, NativeImage)`; also `DynamicTexture(name,w,h,useCalloc)` + `upload()` | class renamed; `getPixels()/setPixels()` available |
| 24 | `net.minecraft.client.texture.NativeImage` | `com.mojang.blaze3d.platform.NativeImage` | `setColorArgb` **gone** → `setPixel(int,int,int)` / `setPixelABGR(int,int,int)`; safest: `NativeImage.read(byte[] png)` |
| 25 | `Identifier.of("ns","path")` | `Identifier.fromNamespaceAndPath("ns","path")` | `Identifier.parse("ns:path")`, `withDefaultNamespace` also exist |
| 26 | `net.minecraft.util.Identifier` | `net.minecraft.resources.Identifier` | package move |
| 27 | `AbstractTexture` | same, with `getTexture()/getTextureView()/getSampler()` | needed for `TextureSetup` |

### 6.3 World / registry / misc

| # | 1.21.8 | 26.2 | Note |
|---|---|---|---|
| 28 | `RegistryKey<World>` | `ResourceKey<Level>` | `net.minecraft.resources.ResourceKey`, `net.minecraft.world.level.Level` |
| 29 | `World.OVERWORLD` | `Level.OVERWORLD` (`NETHER`, `END`) | |
| 30 | `client.world` | `client.level` (`public ClientLevel level`) | |
| 31 | `client.world.getRegistryKey()` | `client.level.dimension()` (`Level.dimension()` → `ResourceKey<Level>`) | |
| 32 | `Text.literal/translatable` | `Component.literal/translatable` | `net.minecraft.network.chat.Component` |
| 33 | `client.getCurrentServerEntry().address` | `client.getCurrentServer().ip` | `ServerData.ip` public field |
| 34 | `client.setScreen(screen)` | `client.setScreenAndShow(screen)` | `Minecraft.setScreen` removed |
| 35 | `client.keyboard.setClipboard(s)` | `client.keyboardHandler.setClipboard(s)` | field rename |
| 36 | `player.sendMessage(Text, false)` | `player.sendSystemMessage(Component)` | |
| 37 | `client.inGameHud.getChatHud().addMessage(Text)` | `player.sendSystemMessage(Component)` (or `ChatComponent.addClientSystemMessage`) | `Gui` has no public chat accessor in 26.2 |
| 38 | `Util.getOperatingSystem().open(URI)` | `Util.getPlatform().openUri(URI)` | `Util$OS.openUri(URI)` / `openUri(String)` |
| 39 | `ButtonWidget.builder(Text, press).dimensions(x,y,w,h).build()` | `Button.builder(Component, Button.OnPress).bounds(x,y,w,h).build()` | `Button` (not `ButtonWidget`) |
| 40 | `screen.addDrawableChild(w)` | `addRenderableWidget(w)` | same generic bounds |
| 41 | `screen.close()` | `onClose()` / `setScreenAndShow(parent)` | |
| 42 | `client.getWindow().getScaledWidth()/Height()` | `getGuiScaledWidth()/getGuiScaledHeight()` | |
| 43 | `client.getWindow().getFramebufferWidth()/Height()` | `getWidth()/getHeight()` | what Xaero uses |
| 44 | `client.execute(runnable)` | inherited from `BlockableEventLoop` — still `execute(Runnable)` | not declared on `Minecraft` itself |
| 45 | `ClientPlayConnectionEvents.JOIN` | same; callback `onPlayReady(ClientPacketListener, PacketSender, Minecraft)` | verified in `fabric-networking-api-v1-6.3.4` |
| 46 | `ClientTickEvents.END_CLIENT_TICK` | same; `onEndTick(Minecraft)` | verified in `fabric-lifecycle-events-v1-4.1.4` |
| 47 | `Screen.mouseClicked(double,double,int)` | `mouseClicked(MouseButtonEvent, boolean)` — `event.x()`, `event.y()`, `event.button()` | |
| 48 | `Screen.keyPressed(int,int,int)` | `keyPressed(KeyEvent)` — `key()`, `scancode()`, `modifiers()` | |
| 49 | `Screen.charTyped(char,int)` | `charTyped(CharacterEvent)` — `codepoint()` (int; use `Character.toChars`) | |
| 50 | `Screen.mouseScrolled(double,double,double,double)` | unchanged | |
| 51 | mixin method pairs `{"render","method_25394"}` | single official name `extractRenderState` | 26.2 runtime uses official names (evidence: `libs/xaeroworldmap-…jar` contains `GuiGraphicsExtractor`) |

### 6.4 Xaero-side ABI (1.39.13 / 25.2.16 → 1.47.2 / 26.6.2)

Verified against `libs/xaeroworldmap-fabric-26.2-1.47.2.jar` and `libs/xaerominimap-fabric-26.2-26.6.2.jar` with `javap -p`:

| # | 1.21.8 reference used | 26.2 | Consequence for the port |
|---|---|---|---|
| 52 | `GuiMap.render(DrawContext,int,int,float)` | `public void extractRenderState(GuiGraphicsExtractor,int,int,float)` desc `(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V` | new method name |
| 53 | `GuiMap.renderPreDropdown(DrawContext,int,int,float)` | `protected void renderPreDropdown(GuiGraphicsExtractor,int,int,float)` | same name, new type |
| 54 | `@Inject` at `GETFIELD xaero/map/settings/ModSettings;renderArrow:Z` | **field deleted** (`javap -p` shows no `renderArrow`) | anchor gone — see below |
| 55 | `changeZoom(DI)V` containing **two** `0.0625D` constants | `private void changeZoom(double,int)` desc `(DI)V` still exists, but `0.0625` now appears **once**, in `private void applyZoomLimits()` (`GuiMap.java:787-806`) | retarget `@ModifyExpressionValue(method="applyZoomLimits()V", at=@At(value="CONSTANT", args="doubleValue=0.0625"), require=1)`; also `UNLIMITED_ZOOM_OUT` raises the floor to `0.001953125` |
| 56 | `GuiMap.drawArrowOnMap(PoseStack,VertexConsumer,double,double,float,double)` | same, desc `(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;DDFD)V` | candidate anchor |
| 57 | `GuiMap.cameraX/cameraZ/scale/userScale/screenScale/static destScale` | all present, same names/types | unchanged |
| 58 | `GuiMap.lastViewedDimensionId:RegistryKey<World>` | `ResourceKey<Level>` (`javap -p`) | type swap only |
| 59 | `GuiMap.zoomAnim:Animation`, `leftMouseButton:MapMouseButtonPress` | same (`xaero.map.animation.Animation`, fields `isDown/clicked/pressedAtX/pressedAtY`) | unchanged |
| 60 | `GuiMap.getScaleMultiplier(int)` | `private double getScaleMultiplier(int)` | unchanged |
| 61 | `GuiMap.mapProcessor` | `private xaero.map.MapProcessor mapProcessor` | shadow it to read `getMapWorld().getCurrentDimensionId()` (exists, returns `ResourceKey<Level>`) |
| 62 | `HudMod.INSTANCE.getSettings().minimapShape == 0` (circular) | `minimapShape` field gone; use `HudMod.INSTANCE.getHudConfigs().getClientConfigManager().getEffective(MinimapProfiledConfigOptions.SHAPE)`; **`shape == 1` is the circle** (`reference/xaero-mm-src/xaero/common/minimap/render/MinimapRenderer.java:147,156`) | inverted test vs 1.21.8 |
| 63 | `MinimapRenderer.render(MinimapSession, ModuleRenderContext, DrawContext, float)` | `render(MinimapSession, ModuleRenderContext, GuiGraphicsExtractor, float)` | new type |
| 64 | `renderOutsidePip(...)` | `(Lxaero/hud/minimap/module/MinimapSession;IIIIDFIFLnet/minecraft/client/gui/GuiGraphicsExtractor;)V` — args `(session, x, y, screenW, screenH, screenScale, minimapScale, configuredWidth, partialTicks, guiGraphics)` | update `@At` target descriptor |
| 65 | `XaeroMinimapSession.getCurrentSession()` | present | unchanged |
| 66 | `MinimapProcessor.getMinimapZoom()` | present | unchanged |
| 67 | `Waypoint(int x,int y,int z,String name,String initials,WaypointColor,WaypointPurpose,boolean temp,boolean yIncluded)` | present; `WaypointColor.AQUA` present | unchanged |
| 68 | `ModuleRenderContext` public fields `x,y,w,h,screenWidth,screenHeight,screenScale` | identical (`reference/xaero-mm-src/xaero/hud/render/module/ModuleRenderContext.java:1-19`) | unchanged |
| 69 | `WorldMap.INSTANCE`, `WorldMap.guiTextures` | present | unchanged |
| 70 | `xaero.map.render.util.GuiRenderUtil.flushGUI()` | **moved** to `xaero.lib.client.render.util.GuiRenderUtil` (XaeroLib 1.8.5): `static void flushGUI()` + new `static void submitBlit(GuiGraphicsExtractor, RenderPipeline, GpuTextureView, GpuSampler, int, int, int, int, float, float, float, float, int)` | update the import; prefer `submitBlit` for quads |

**Recommended new surface anchor (§6.4.1).** Two viable anchors, in order of preference:

1. `@Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;addGuiElement(Lnet/minecraft/client/renderer/state/gui/GuiElementRenderState;)V", ordinal = 0, shift = At.Shift.AFTER), require = 1, remap = false)` — lands immediately after Xaero submits its map FBO (the only `addGuiElement` call in `GuiMap`, line 952), so our elements sort above the map and below the immediately-drawn arrows/waypoints/labels. Keep `ordinal = 0` even though there is currently one match: if Xaero adds a second submission, the injector would otherwise fire twice.
2. Fallback: `@At(value = "INVOKE", target = "Lxaero/map/MapProcessor;updateCaveStart()V", shift = At.Shift.AFTER)` (`GuiMap.java:970`) — same position, but `lastViewedDimensionId` is not yet assigned; read the dimension from `mapProcessor.getMapWorld().getCurrentDimensionId()` instead.

Do **not** anchor on `renderPreDropdown` for the tile surface: it runs after arrows/labels and would paint tiles over Xaero's own overlay. Keep `renderPreDropdown` for the *interactive* UI (top bar/panels/popup), which is exactly what the reference does (`MixinGuiMap.java:70-79`).

> Empirical check required in Milestone 1: confirm the submission order (ours after the FBO blit, before arrows). If the arrows are also deferred elements, move the anchor to the `drawArrowOnMap` invocation with `ordinal = 0, shift = BEFORE` (it is only reached when Xaero's ARROW option is on — acceptable for a second attempt, not as the primary).

### 6.5 Mixin config / build metadata deltas

| Item | Reference | New project |
|---|---|---|
| `compatibilityLevel` | `JAVA_21` | `JAVA_25` (already in `src/client/resources/ria-xaero-map.client.mixins.json`) |
| mixin package | `cn.simmc.map.mixin` | `wander.riamap.client.mixin` (client source set) |
| `fabric.mod.json` deps | `xaeroworldmap =1.39.13`, `xaerominimap =25.2.16` | pin `=1.47.2` / `=26.6.2` (exact pins turn ABI drift into a load-time error, which the reference relies on) |
| Java | 21 | 25 (`build.gradle` `options.release = 25`) |
| Loom | 1.17.13 (`fabric-loom`) | 1.19-SNAPSHOT (`net.fabricmc.fabric-loom`) |
| mapping | default (Yarn) | default (Mojang official — jars in the loom cache are already official-named) |

---

## 7. Port order

Each milestone compiles and is testable on its own. "Files" are the files to add/port *in that milestone*; package root `wander.riamap` (client source set for anything touching MC; main source set for pure logic so unit tests run without the game).

### M0 — Skeleton & pure geometry (no game running needed)

Port (main source set, zero MC imports): `render/{Bounds,MapPoint2D,ScreenPoint,WorldViewport,MapProjection,TileKey,ParentFallback,TileZoomSelector,TileRefreshPolicy,TileRendererLimits,RequestContext,SpatialIndex,PolygonRenderCache,PolygonScanlineRasterizer,PolygonFillPlanner,ScreenLineRasterizer,CircleRectangleClipper,ScaledStroke,ScaledIconGeometry,TextureRenderPlan,ColoredCommandRenderPlanner}`, `model/{MapPoint,MapMarker,PolygonMarker,PolylineMarker,IconMarker,MarkerStyle,PolygonPart,MapSnapshot,MapLayer,SearchEntry,OnlinePlayerEntry}`, `cache/{AtomicFiles,TileCacheEntry,IconCacheEntry,SnapshotCacheEntry,TileDiskCache,IconDiskCache,SnapshotDiskCache}`, `search/{SearchIndex,FavoritesStore}`, `config/RiaMapConfig`(new).
Tests: `MapProjectionTest`, `TileZoomSelectorTest`, `TileSelectionTest`, `SpatialIndexTest`, `Polygon*Test`, `Scaled*Test`, `TextureRenderPlanTest`, `ColoredCommandRenderPlannerTest`, `TileDiskCacheTest`, `IconDiskCacheTest`, `SnapshotDiskCacheTest`, `SearchIndexTest`, `FavoritesStoreTest`.

### M1 — Xaero surface + one static quad (first visual milestone)

`client/RiaMapClient` (bootstrap, join/disconnect), `client/mixin/MixinGuiMap` (surface anchor + `renderPreDropdown` + input), `client/render/{GuiRenderBatch,TexturedQuadSubmitter}` (the latter wraps `GuiRenderUtil.submitBlit`), `client/integration/{XaeroCompatibility,DimensionVisibility}`.
Acceptance: a single 256×256 checker texture is drawn exactly over the Xaero map at `cameraX/cameraZ`, under arrows, and disappears in the Nether.

### M2 — Dynmap discovery, config, refresh, snapshot

`net/{MapHttpClient,DynmapDataSource,DynmapConfigParser,DynmapMarkersParser,DynmapPlayersParser}`, `client/config/{ServerActivationService,MapProfile}`, `net/RefreshCoordinator`, `parse/HtmlTextSanitizer`, `client/gui` models, `client/command/RiaMapCommand`.
Acceptance: `/riamap refresh` populates a snapshot; markers render as *coloured rectangles* (no icons yet); cached snapshot survives restart.

### M3 — Tiles

`client/render/{TileRenderer (from SquaremapTileRenderer),DynmapTileSource,WorldMapRenderSession,WorldMapSessionSlot,WorldMapTileSource,WorldMapIconRegistry}`, `client/render/{MinecraftTextureBackend,GpuHandle}`, `client/render/PngTileDecoder`, `client/render/WorldMapOverlayRenderer`, `client/render/LayerRenderer`.
Acceptance: pan/zoom/rotate-free world map with correct LOD and no seams; F3+T reloads; disconnect releases GPU.

### M4 — Minimap

`client/render/MinimapOverlayRenderer` (+ `Clip`), `client/mixin/MixinMinimapRenderer`, circular clipping path in `RiaMapClient.renderMinimap`, `SHAPE==1` detection.
Acceptance: square and circle minimaps, markers clipped, background toggle, zoom follow.

### M5 — Top bar, panels, detail popup (redesigned)

`client/gui/{MapToolbar,LayerPanel,DetailPopup,SearchOverlay,FavoritesOverlay,OnlinePlayersOverlay,WorldMapUiController (new)}`, `client/gui/theme/UiTheme` (extract the palette/constants), `client/gui/DynmapLayerCatalog`.
Acceptance: §4.6 interaction contract, one panel at a time, ESC unwind, hover tooltip, right-click detail, 4 actions.

### M6 — Icons

`net/IconResourceLoader` (Dynmap icon URLs + player faces), `client/render/IconTextureRegistry`, `client/render/MinecraftIconTextureBackend`, bundled fallback asset.
Acceptance: icon upload budget respected, failed icons fall back once, no leaks across reconnects.

### M7 — Integration polish

`client/integration/{XaeroScaleMath,XaeroZoomDecision,XaeroWaypointBridge}`, HOME fit / full-world mode (`RiaMapClient.fullWorldMode`, `leaveFullWorldMode`, `worldMapZoomFloor`), `client/gui/RiaMapConfigScreen`, ModMenu hook, wiki page/`openUri`.
Acceptance: the §8.3 manual script.

### M8 — Hardening

Startup/teardown soak, 30-min pan/zoom leak check, HTTP fault injection (timeouts, 304 storms, 500s), corrupt-cache quarantine, `version` migration, README/docs.

### 7.1 Copy nearly verbatim (package rename + ≤20 lines)

`AtomicFiles`; `TileDiskCache`/`IconDiskCache`/`SnapshotDiskCache` (key/field renames only); `HttpResult/HttpStatus/HttpValidators/Cancellable`; `SquaremapHttpClient`→`MapHttpClient`; `HtmlTextSanitizer`; `SearchIndex`(layer ids only)/`FavoritesStore`; `DetailPopup`/`MapToolbar`/`LayerPanel`/`SearchOverlay`/`FavoritesOverlay`/`OnlinePlayersOverlay`; models `MapPoint/MapMarker/PolygonPart/MapLayer/MapSnapshot/SearchEntry/OnlinePlayerEntry`; `MapProjection/Bounds/MapPoint2D/ScreenPoint/WorldViewport/TileKey/ParentFallback/TileZoomSelector/TileRefreshPolicy/TileRendererLimits/RequestContext`; `SpatialIndex/PolygonRenderCache/PolygonScanlineRasterizer/PolygonFillPlanner/ScreenLineRasterizer/CircleRectangleClipper/ScaledStroke/ScaledIconGeometry/TextureRenderPlan/ColoredCommandRenderPlanner`; `WorldMapOverlayRenderer`(border id); `WorldMapInputRouting`; `WorldMapSessionSlot`; `IconTextureRegistry`; `XaeroCompatibility`; `XaeroScaleMath`; `XaeroZoomDecision`; `SimmcMapModMenuIntegration`.

### 7.2 Must be rewritten (squaremap / 1.21.8 assumptions)

`SimmcMapClient`; `config/ConnectionProfile` + `ServerActivationService` (world model); `config/SimmcMapConfig` (schema v1); `HttpSquaremapDataSource`; `HttpTileSource`; `SquaremapSettingsParser`; `SquaremapMarkersParser`; `PlayersParser`; `LandDetailsParser`; `SquaremapWorldSettings`→`TileScheme`; `SquaremapTileRenderer` (split; `DynmapTileSource`); `MinecraftTextureBackend` + `MinecraftNativeTextureUploader`; `BatchedColoredQuadGuiElementRenderState`; `WorldMapUiController`; `SimmcMapConfigScreen`; `MixinGuiMap`; `MixinMinimapModuleRenderer` (descriptor); `SimmcMapCommand`; `LayerPanel.LAYERS`/`SearchIndex.LAYER_PRIORITY`/`ScaledIconGeometry.maximumFactor` (layer ids); `IconResourceLoader` (URLs); `LandDetails`.

---

## 8. Testing notes

### 8.1 Portable almost as-is (pure Java, no MC types)

| Test (lines) | What it pins | Port action |
|---|---|---|
| `render/MapProjectionTest` (56) | round-trip ±1e-9, non-finite rejection, scale validation | copy |
| `render/TileZoomSelectorTest` (120) | initial/stabilize incl. hysteresis boundaries | copy |
| `render/TileSelectionTest` (112) | ring order, limits, namespace filter | copy (TileScheme) |
| `render/WorldMapHitTestTest` (207) | polygon/polyline/icon hit rules, topmost-wins | copy |
| `render/WorldMapCompositionTest` (464) | exact/parent UVs, draw order (tiles before markers), session input atomicity | copy |
| `render/WorldMapSessionSlotTest` (153) | install/update/close semantics, no double-close | copy |
| `render/WorldMapRenderSessionReliabilityTest` (253) | failure paths keep drawing, budgets, invalidation | copy |
| `render/SquaremapTileRendererPipelineTest` (2 840) | the full tile pipeline spec (LOD, pin/evict, revalidate, backoff, races) | **port first** — rename to `TileRendererPipelineTest`, adapt `SquaremapWorldSettings`→`TileScheme` |
| `render/{SpatialIndexTest,PolygonRenderCacheTest,PolygonScanlineRasterizerTest,PolygonFillPlannerTest,ScreenLineRasterizerTest,ScaledStrokeTest,ScaledIconGeometryTest,CircleRectangleClipperTest,TextureRenderPlanTest,ColoredCommandRenderPlannerTest,TileRefreshPolicyTest,MinimapVisibilityTest}` | pure geometry | copy |
| `render/PixelDecodedTileTest` (25) | decoder contract | adapt |
| `render/MinecraftTextureBackendTest` (90) | ARGB→uploader handoff with a fake uploader | adapt to `GpuHandle` |
| `render/IconTextureRegistryTest` (139) | status machine, queue cap, generation invalidation | copy |
| `cache/{TileDiskCacheTest(910),SnapshotDiskCacheTest(129),IconDiskCacheTest(80)}` | container layout, integrity, quarantine, LRU, pins | copy |
| `network/{SquaremapHttpClientTest(229),IconResourceLoaderTest(221)}` | coalescing, 304, timeouts, byte caps, PNG validation | copy; add Dynmap URL cases |
| `network/RefreshCoordinatorTest` (508) | cadence/backoff/coalescing/restore/privacy | copy (inject Dynmap parsers) |
| `config/{SimmcMapConfigTest(524),ServerActivationServiceTest(91)}` | clamps, URL/host safety, activation matrix | adapt to new schema + worlds |
| `search/{SearchIndexTest(287),FavoritesStoreTest(128)}` | ranking, stable keys, rebind | adapt ids |
| `gui/{DetailPopupModelTest(76),MapToolbarStateTest(41),OnlinePlayersOverlayModelTest(48)}` | popup paging/scroll, toolbar toggle/escape, player row status | copy |
| `integration/{XaeroScaleMathTest(30),XaeroZoomDecisionTest(28),WaypointRequestTest(35),XaeroCompatibilityMetadataTest(35),XaeroMixinContractTest(49),DimensionVisibilityTest(23)}` | scale algebra, waypoint sanitization, **mixin contract** | adapt (contract test must be rewritten for new anchors) |
| `metadata/FabricMetadataTest`, `i18n/TranslationCompletenessTest` | mod metadata + lang key parity | adapt |

### 8.2 Needs new fixtures

* `DynmapMarkersParser`: `markers-<world>.json` with `sets`, `markers{}` (icon URLs incl. `default`), `areas{}` (2-point rectangle, N-point polygon, hole-free), `circles{}` (ellipse), `lines{}`, malformed entries, unknown types, oversized values, HTML `desc` with `<script>`.
* `DynmapPlayersParser`: `{timestamp, players:[{account,world,x,y,z}]}` — missing coords, NaN/inf, world mismatch, empty list, `up/world/<w>/<ts>` variant with `timestamp`.
* `DynmapConfigParser` + `DynmapDataSource`: `dynmap_config.json` (multi-world, multi-map prefix, `updaterate`), 404/HTML fallback, `up/configuration` variant, and a probe of the tile template.
* `TileScheme`: golden table of `(zoom, span, boundary)` for the RIA numbers once §5.6 is confirmed.
* New 26.2-only tests: `GuiRenderBatchTest` (quad batching math), `BlitUvTest` (normalized UV mapping + floor/ceil snapping), `TextureUploadTest` (fake `TextureManager`, asserts one register/release per handle), `MixinAnchorTest` (reflectively assert the anchor method/field exist in the Xaero jars — replaces `XaeroMixinContractTest`).

### 8.3 Manual acceptance (rewrite of `docs/testing/manual-acceptance.md`)

1. Join each of `zth/naraku/houtu/eden`, open the world map: tiles, marker layers, hover, right-click detail, wiki page, search, favorites, players, locate, fit-world, waypoint creation.
2. Square **and** circle minimap, background off/on, marker clipping, zoom sync.
3. Switch dimensions: overlay hides outside the configured dimension; returning restores without a reload.
4. Disconnect / reconnect / kill network: cached tiles+markers still draw; no thread or GL leak; no crash on `F3+T` mid-flight.
5. Xaero-only path: with the mod's backend unreachable the game behaves exactly as vanilla Xaero (fail-closed, one chat warning).

### 8.4 Benchmark

`render/RenderCoreBenchmarkTest` (111) times the pure planning path. Keep it; add a 128-tile/1 000-marker case matching the new `MAX_VISIBLE_TILES` and Dynmap area counts. Budgets from the reference: planning must stay well under 1 ms per frame at 128 tiles + 4 000 polygon rings, otherwise `ColoredCommandRenderPlanner`'s 2-entry cache is thrashing (`:58-73`).

---

## Appendix A — Quick file map (reference → new)

| Reference | New (proposed) |
|---|---|
| `SimmcMapClient` | `wander.riamap.client.RiaMapClient` + `client/render/WorldMapSurfaceRenderer` |
| `config/SimmcMapConfig` | `wander.riamap.config.RiaMapConfig` (main source set) |
| `config/ServerActivationService`, `ConnectionProfile` | `wander.riamap.config.{ServerActivation,MapProfile}` |
| `network/SquaremapHttpClient` | `wander.riamap.net.MapHttpClient` |
| `network/HttpSquaremapDataSource` | `wander.riamap.net.DynmapDataSource` |
| `network/HttpTileSource` | `wander.riamap.net.DynmapTileSource` |
| `network/RefreshCoordinator` | `wander.riamap.net.RefreshCoordinator` |
| `parse/SquaremapSettingsParser` | `wander.riamap.parse.DynmapConfigParser` |
| `parse/SquaremapMarkersParser` | `wander.riamap.parse.DynmapMarkersParser` |
| `parse/PlayersParser` | `wander.riamap.parse.DynmapPlayersParser` |
| `parse/LandDetailsParser` | `wander.riamap.parse.RiaPlaceDetailsParser` |
| `render/SquaremapTileRenderer` | `wander.riamap.client.render.TileRenderer` (client set; logic in main set if possible) |
| `render/WorldMapRenderSession` | same name |
| `render/MinecraftTextureBackend` | `wander.riamap.client.render.TextureBackend26` |
| `render/BatchedColoredQuadGuiElementRenderState` | `wander.riamap.client.render.GuiRenderBatch` |
| `gui/WorldMapUiController` | `wander.riamap.client.gui.WorldMapUiController` + `UiTheme` |
| `mixin/MixinGuiMap` | `wander.riamap.client.mixin.MixinGuiMap` |
| `mixin/MixinMinimapModuleRenderer` | `wander.riamap.client.mixin.MixinMinimapRenderer` |

## Appendix B — Verified 26.2 signatures (copy-paste reference)

```java
// GuiGraphicsExtractor
void fill(int x1, int y1, int x2, int y2, int argb);
void text(Font font, Component text, int x, int y, int color, boolean shadow);
void blit(RenderPipeline p, Identifier id, int x, int y, float u, float v, int w, int h, int texW, int texH);
void blit(GpuTextureView view, GpuSampler sampler, int x, int y, int w, int h,
          float u0, float v0, float u1, float v1);
void enableScissor(int l, int t, int r, int b);  void disableScissor();
Matrix3x2fStack pose();  int guiWidth();  int guiHeight();

// custom GUI element
interface GuiElementRenderState extends ScreenArea {
    void buildVertices(VertexConsumer c);
    RenderPipeline pipeline();
    TextureSetup textureSetup();
    ScreenRectangle scissorArea();
    ScreenRectangle bounds();               // from ScreenArea
}
// submit: Minecraft.getInstance().gameRenderer.gameRenderState().guiRenderState
//             .addGuiElement(new MyState(...));
// vertex:  c.addVertexWith2DPose(pose, x, y).setColor(argb);

// XaeroLib helper (preferred for textured quads; xaerolib-fabric-26.2-1.8.5.jar)
xaero.lib.client.render.util.GuiRenderUtil.submitBlit(guiGraphics, RenderPipelines.GUI_TEXTURED,
        GpuTextureView view, GpuSampler sampler, int x, int y, int w, int h,
        float u0, float v0, float u1, float v1, int color);
xaero.lib.client.render.util.GuiRenderUtil.flushGUI();

// textures
TextureManager.register(Identifier id, AbstractTexture t);   // DynamicTexture extends AbstractTexture
TextureManager.release(Identifier id);
DynamicTexture(Supplier<String> label, NativeImage image);   // NativeImage in com.mojang.blaze3d.platform
NativeImage.read(byte[] png);  NativeImage.read(InputStream in);

// input
boolean mouseClicked(MouseButtonEvent e, boolean doubleClick);  // e.x(), e.y(), e.button()
boolean keyPressed(KeyEvent e);                                // e.key(), e.scancode(), e.modifiers()
boolean charTyped(CharacterEvent e);                           // e.codepoint()
boolean mouseScrolled(double x, double y, double h, double v);
void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);
```

## Appendix C — Open questions for the parent agent

1. **Dynmap tile scheme** for the RIA instance (path template, `MAP_SIZE`, zoom direction). Blocks M3 only; everything else proceeds.
2. **Dimension ids** for `houtu`/`eden` (`ria:houtu`? `minecraft:the_end`?) and whether `naraku` is the nether (`minecraft:the_nether`).
3. **Layer/set ids** RIA actually publishes (the old 7 squaremap layers do not exist on Dynmap); needed for `DynmapLayerCatalog` defaults and `favoriteKeys` migration.
4. **Wiki integration shape** — REST search vs static titles vs marker `desc` links; affects the detail popup pages and `markers.clickBehavior`.
5. Whether to keep squaremap as a secondary backend behind `backend.kind` (cheap: `DynmapDataSource` and `SquaremapDataSource` behind one `MapDataSource` interface + one `TileScheme`), or delete it entirely.
