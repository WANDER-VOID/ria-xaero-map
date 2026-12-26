const res = await fetch('https://api.modrinth.com/v2/project/fabric-api/version?loaders=%5B%22fabric%22%5D');
const json = await res.json();
for (const v of ['26.3', '26.2', '26.1']) {
  const matches = json.filter(x => x.game_versions.includes(v));
  console.log(`=== ${v} ===`);
  console.log(matches.slice(0, 3).map(x => `${x.version_number}`).join('\n'));
}
