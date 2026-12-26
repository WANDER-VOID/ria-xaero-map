import fs from 'node:fs';
const file = process.argv[2] ?? 'tools/cache/zth-markers-real.json';
const j = JSON.parse(fs.readFileSync(file, 'utf8'));
const sets = j.sets ?? {};
console.log('sets:', Object.keys(sets).length);
for (const [id, s] of Object.entries(sets)) {
  const mc = Object.keys(s.markers ?? {}).length;
  const ac = Object.keys(s.areas ?? {}).length;
  const lc = Object.keys(s.lines ?? {}).length;
  const cc = Object.keys(s.circles ?? {}).length;
  console.log(`[${id}] label=${JSON.stringify(s.label)} hide=${s.hide} prio=${s.layerprio} m=${mc} a=${ac} l=${lc} c=${cc}`);
  const first = Object.entries(s.markers ?? {})[0];
  if (first) console.log('   sample:', JSON.stringify(first).slice(0, 500));
}
