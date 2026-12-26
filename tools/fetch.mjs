// Dev helper: fetch a URL with Node's TLS stack and save raw bytes.
// Usage: node tools/fetch.mjs <url> <outFile> [--text]
const url = process.argv[2];
const out = process.argv[3];
const asText = process.argv.includes('--text');
if (!url || !out) {
  console.error('usage: node tools/fetch.mjs <url> <outFile> [--text]');
  process.exit(2);
}
const res = await fetch(url, {
  headers: {
    'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) ria-xaero-map-dev/0.1',
    'Accept': '*/*',
  },
  redirect: 'follow',
});
console.error(`HTTP ${res.status} ${res.statusText} -> ${res.url}`);
if (!res.ok) {
  console.error(await res.text().catch(() => ''));
  process.exit(1);
}
const buf = Buffer.from(await res.arrayBuffer());
const { writeFileSync, mkdirSync } = await import('node:fs');
const { dirname } = await import('node:path');
mkdirSync(dirname(out), { recursive: true });
writeFileSync(out, buf);
console.error(`saved ${buf.length} bytes to ${out}`);
if (asText) console.log(buf.toString('utf8').slice(0, 2000));
