const versions = ['26.3', '26.1'];
for (const v of versions) {
  for (const project of ['xaeros-world-map', 'xaeros-minimap']) {
    const url = `https://api.modrinth.com/v2/project/${project}/version?game_versions=%5B%22${v}%22%5D&loaders=%5B%22fabric%22%5D`;
    const res = await fetch(url);
    const json = await res.json();
    console.log(`=== ${project} ${v} : ${json.length} ===`);
    console.log(json.slice(0, 4).map(x => `${x.version_number} ${x.files[0].filename} ${x.files[0].url}`).join('\n'));
  }
}
