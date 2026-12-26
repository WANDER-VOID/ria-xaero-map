import fs from 'node:fs';
const j = JSON.parse(fs.readFileSync('tools/cache/zth-markers-real.json', 'utf8'));
const tori = j.sets.Tori.markers;
for (const [id, m] of Object.entries(tori)) {
  if (String(m.label).includes('风满楼')) console.log(id, JSON.stringify(m));
}
