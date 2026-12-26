import fs from 'node:fs';
const j = JSON.parse(fs.readFileSync('tools/cache/zth-world.json', 'utf8'));
const names = (j.updates || []).filter(u => u.type === 'tile').map(u => u.name);
const byPrefix = {};
for (const n of names) {
  const p = n.split('/')[0];
  byPrefix[p] = (byPrefix[p] || 0) + 1;
}
console.log('updates', names.length, byPrefix);
console.log(names.filter(n => n.startsWith('flat/')).slice(0, 20));
const uniqueDirs = [...new Set(names.map(n => n.split('/').slice(0, 2).join('/')))];
console.log('sample dirs', uniqueDirs.slice(0, 20));
