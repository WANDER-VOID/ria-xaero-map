// tools/research/gen-tile-specs.mjs
// Generates probe specs for Dynmap HDMap tile URLs (RIA flat map) using the
// formula documented in docs/research/ria-data.md. Also a reference
// implementation of the block->tile math for the Java port.
//
// Usage: node tools/research/gen-tile-specs.mjs
// Writes tools/research/specs/04-tiles-zooms.json and 05-tiles-extra.json
import { writeFileSync } from 'node:fs';

// ----- reference tile math (flat / top-down HDMap) -------------------------
// mapX = m00*x + m01*y + m02*z ; mapY = m10*x + m11*y + m12*z  (from worldtomap)
// For zth flat: mapX = 4x, mapY = -4z  (map units are "native map pixels")
const TILE = 128;
const FLAT = { wm: [4, 0, 0, 0, 0, -4, 0, 1, 0] }; // zth/naraku/houtu/eden share scale=4

export function blockToMap(x, z, m = FLAT) {
  return { mx: m.wm[0] * x + m.wm[2] * z, my: m.wm[3] * x + m.wm[5] * z };
}

// tile index at file zoom level a (a = 0 is native zoom; higher a = zoomed out,
// each step halves resolution / doubles the block span)
export function blockToTile(x, z, a = 0, m = FLAT) {
  const { mx, my } = blockToMap(x, z, m);
  const step = Math.pow(2, a + 5); // = 2^a * 32 blocks  (in map px: 2^a*128)
  const tx = Math.pow(2, a) * Math.floor(mx / (TILE * Math.pow(2, a)));
  const ty = -Math.pow(2, a) * Math.floor((TILE - my) / (TILE * Math.pow(2, a)));
  void step;
  return { tx, ty };
}

export function tileUrl(base, world, prefix, a, tx, ty, fmt = 'jpg') {
  const dirX = tx >> 5; // Math.floor(tx/32)
  const dirY = ty >> 5;
  const zp = 'z'.repeat(a) + (a ? '_' : '');
  return `${base}${world}/${prefix}/${dirX}_${dirY}/${zp}${tx}_${ty}.${fmt}`;
}

// ----- specs ---------------------------------------------------------------
const BASE = 'https://satellite.ria.red/map/_zth/tiles/';
const out = [];
const push = (a, x, z, tag) => {
  const { tx, ty } = blockToTile(x, z, a);
  out.push({ url: tileUrl(BASE, 'world', 'flat', a, tx, ty), out: `tiles/zth-flat-a${a}/${tag}_${tx}_${ty}.jpg` });
};

// 风满楼 (Tori marker_188) at 7941,81,10824
for (const a of [1, 2, 3, 4, 5]) push(a, 7941, 10824, 'fml');
// world spawn / map center (-643,-1562)
for (const a of [0, 1, 2, 3, 4, 5]) push(a, -643, -1562, 'center');
// origin 0,0
for (const a of [0, 2, 5]) push(a, 0, 0, 'origin');

const write = (p, v) => writeFileSync(p, JSON.stringify(v, null, 1));
write('tools/research/specs/04-tiles-zooms.json', out);

const extra = [
  // unrendered / far away tiles: confirm 404 vs blank image
  { url: tileUrl(BASE, 'world', 'flat', 5, 32 * 500, -32 * 500), out: 'tiles/missing/far_50000.jpg' },
  { url: tileUrl(BASE, 'world', 'flat', 0, 9999, 9999), out: 'tiles/missing/far_native.jpg' },
  // wrong extension (map is jpg) - is there a png fallback?
  { url: tileUrl(BASE, 'world', 'flat', 0, 248, -339, 'png'), out: 'tiles/missing/ext_png.png' },
  // surface map, isometric, to compare format/availability
  { url: 'https://satellite.ria.red/map/_zth/tiles/world/t/0_0/0_0.jpg', out: 'tiles/surface-sample.jpg' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/world/t/0_0/z_0_0.jpg', out: 'tiles/surface-sample-z1.jpg' },
  // icon URLs
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/N1.png', out: 'icons/zth/N1.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/N2.png', out: 'icons/zth/N2.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/N3.png', out: 'icons/zth/N3.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/N4.png', out: 'icons/zth/N4.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/orangeflag.png', out: 'icons/zth/orangeflag.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/pin.png', out: 'icons/zth/pin.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/world.png', out: 'icons/zth/world.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/default.png', out: 'icons/zth/default.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/bricks.png', out: 'icons/zth/bricks.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/SAS_110px.png', out: 'icons/zth/SAS_110px.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/SA3_40px.png', out: 'icons/zth/SA3_40px.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/TR100px.png', out: 'icons/zth/TR100px.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/TR100px.png.png', out: 'icons/zth/TR100px.png.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/codusk.png', out: 'icons/zth/codusk.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/go.png', out: 'icons/zth/go.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/temple.png', out: 'icons/zth/temple.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/redflag.png', out: 'icons/houtu/redflag.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/1.png', out: 'icons/eden/1.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/NarakuPortal1.png', out: 'icons/naraku/NarakuPortal1.png' },
  { url: 'https://satellite.ria.red/map/_houtu/tiles/_markers_/N1.png', out: 'icons/houtu/N1.png' },
  { url: 'https://satellite.ria.red/map/_eden/tiles/_markers_/1.png', out: 'icons/eden/1-houtu-check.png' },
  { url: 'https://satellite.ria.red/map/_naraku/tiles/_markers_/NarakuPortal1.png', out: 'icons/naraku/NarakuPortal1-houtu-check.png' },
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/does-not-exist-icon.png', out: 'icons/missing-icon.png' },
  // marker JSONs, all four worlds
  { url: 'https://satellite.ria.red/map/_zth/tiles/_markers_/marker_world.json', out: 'markers/zth-marker_world.json' },
  { url: 'https://satellite.ria.red/map/_naraku/tiles/_markers_/marker_world.json', out: 'markers/naraku-marker_world.json' },
  { url: 'https://satellite.ria.red/map/_houtu/tiles/_markers_/marker_world.json', out: 'markers/houtu-marker_world.json' },
  { url: 'https://satellite.ria.red/map/_eden/tiles/_markers_/marker_world.json', out: 'markers/eden-marker_world.json' },
];
write('tools/research/specs/05-tiles-extra.json', extra);

console.log(out.concat(extra).map((s) => s.url).join('\n'));
console.log(`\n# ${out.length} zoom tiles, ${extra.length} extra urls`);
