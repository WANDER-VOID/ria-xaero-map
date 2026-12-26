import fs from 'node:fs';
const cfg = JSON.parse(fs.readFileSync('tools/cache/zth-configuration.json', 'utf8'));
console.log(JSON.stringify(cfg.worlds.map(w => ({ name: w.name, title: w.title, maps: w.maps.map(m => ({ name: m.name, prefix: m.prefix, title: m.title, tileSize: m.tilescale, zoomOut: m.mapzoomout, zoomIn: m.mapzoomin, scale: m.scale, fmt: m['image-format'] })) })), null, 2));
