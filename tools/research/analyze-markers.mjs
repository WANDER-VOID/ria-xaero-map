// tools/research/analyze-markers.mjs
// Reads Dynmap marker JSON files and prints/saves a structural analysis.
//
// Usage:
//   node tools/research/analyze-markers.mjs <world=path> [...]
// Example:
//   node tools/research/analyze-markers.mjs zth=tools/cache/zth-markers-real.json
//
// Output: JSON report on stdout, and (with --json out.json) saved to file.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';

const argv = process.argv.slice(2);
const jsonOutIdx = argv.indexOf('--json');
const jsonOut = jsonOutIdx >= 0 ? argv[jsonOutIdx + 1] : null;
const pairs = argv.filter((a, i) => a.includes('=') && i !== jsonOutIdx + 1);

const keyUnion = (objs) => {
  const s = new Set();
  for (const o of objs) for (const k of Object.keys(o)) s.add(k);
  return [...s].sort();
};

const report = {};
for (const p of pairs) {
  const [world, path] = p.split('=');
  const raw = JSON.parse(readFileSync(path, 'utf8'));
  const out = { file: path, topLevelKeys: Object.keys(raw).sort(), timestamp: raw.timestamp ?? null, confighash: raw.confighash ?? null, sets: [] };
  for (const [id, set] of Object.entries(raw.sets || {})) {
    const rec = {
      id,
      label: set.label ?? null,
      hide: set.hide ?? null,
      hidden: set.hidden ?? null,
      layerprio: set.layerprio ?? null,
      showlabels: set.showlabels ?? null,
      setKeys: Object.keys(set).sort(),
      counts: {
        markers: Object.keys(set.markers || {}).length,
        areas: Object.keys(set.areas || {}).length,
        lines: Object.keys(set.lines || {}).length,
        circles: Object.keys(set.circles || {}).length,
      },
    };
    const markers = Object.values(set.markers || {});
    const lines = Object.values(set.lines || {});
    const areas = Object.values(set.areas || {});
    const circles = Object.values(set.circles || {});
    if (markers.length) {
      rec.markerKeys = keyUnion(markers);
      rec.markerSample = markers[0];
      rec.icons = [...new Set(markers.map((m) => m.icon))].sort();
      rec.labelCount = markers.length;
      rec.dupLabels = Object.entries(markers.reduce((acc, m) => { acc[m.label] = (acc[m.label] || 0) + 1; return acc; }, {}))
        .filter(([, n]) => n > 1).sort((a, b) => b[1] - a[1]);
      rec.labels = markers.map((m) => m.label);
    }
    if (lines.length) { rec.lineKeys = keyUnion(lines); rec.lineSample = lines[0]; rec.colorValues = [...new Set(lines.map((l) => l.color))]; }
    if (areas.length) { rec.areaKeys = keyUnion(areas); rec.areaSample = areas[0]; }
    if (circles.length) { rec.circleKeys = keyUnion(circles); rec.circleSample = circles[0]; }
    out.sets.push(rec);
  }
  report[world] = out;
}

const text = [];
for (const [world, r] of Object.entries(report)) {
  text.push(`### ${world}  ({${r.topLevelKeys.join(',')}} timestamp=${r.timestamp} confighash=${r.confighash})`);
  for (const s of r.sets) {
    text.push(`- ${s.id}  label="${s.label}" hide=${s.hide} layerprio=${s.layerprio} showlabels=${s.showlabels} counts=${JSON.stringify(s.counts)}`);
    if (s.markerSample) text.push(`    markerKeys=${JSON.stringify(s.markerKeys)} sample=${JSON.stringify(s.markerSample)}`);
    if (s.icons) text.push(`    icons(${s.icons.length})=${JSON.stringify(s.icons)}`);
    if (s.dupLabels && s.dupLabels.length) text.push(`    dupLabels=${JSON.stringify(s.dupLabels)}`);
    if (s.lineSample) text.push(`    lineKeys=${JSON.stringify(s.lineKeys)} sample=${JSON.stringify(s.lineSample)} colors=${JSON.stringify(s.colorValues)}`);
    if (s.areaSample) text.push(`    areaKeys=${JSON.stringify(s.areaKeys)} sample=${JSON.stringify(s.areaSample)}`);
    if (s.circleSample) text.push(`    circleKeys=${JSON.stringify(s.circleKeys)} sample=${JSON.stringify(s.circleSample)}`);
  }
  text.push('');
}
const json = JSON.stringify(report, null, 2);
if (jsonOut) { mkdirSync(dirname(resolve(jsonOut)), { recursive: true }); writeFileSync(jsonOut, json); }
process.stdout.write(text.join('\n'));
