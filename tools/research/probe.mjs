// tools/research/probe.mjs
// Fetch a list of URLs, record full HTTP response metadata, optionally save bodies.
//
// Usage:
//   node tools/research/probe.mjs <spec.json> [--log out.json] [--save-root dir]
//
// spec.json: [ { "url": "...", "out": "relative/or/absolute/path", "method": "GET",
//               "headers": {...}, "noSave": false, "timeoutMs": 20000 } , ... ]
//
// Prints a JSON array of records on stdout. Each record:
//   { url, finalUrl, status, statusText, contentType, contentLength, bytes, sha256,
//     headers:{...selected...}, allHeaders:{...}, savedTo, ms, error }
//
// Dependency free. Intended for research only (never shipped in the mod).
import { readFileSync, writeFileSync, mkdirSync, statSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { dirname, isAbsolute, resolve } from 'node:path';

const specPath = process.argv[2];
if (!specPath) {
  console.error('usage: node tools/research/probe.mjs <spec.json> [--log out.json] [--save-root dir]');
  process.exit(2);
}
const argOf = (name, dflt) => {
  const i = process.argv.indexOf(name);
  return i > 0 && process.argv[i + 1] ? process.argv[i + 1] : dflt;
};
const logPath = argOf('--log', null);
const saveRoot = argOf('--save-root', '.');
const specs = JSON.parse(readFileSync(specPath, 'utf8'));
if (!Array.isArray(specs)) {
  console.error('spec must be a JSON array');
  process.exit(2);
}

const DEFAULT_UA = 'ria-xaero-map-research/0.1 (+https://satellite.ria.red/; Minecraft map client research; contact: local dev)';

const pickHeaders = (h) => {
  const out = {};
  for (const k of [
    'content-type', 'content-length', 'etag', 'last-modified', 'cache-control',
    'expires', 'date', 'server', 'cf-cache-status', 'cf-ray', 'age', 'vary',
    'x-cache', 'via', 'access-control-allow-origin', 'x-powered-by', 'link',
    'content-encoding', 'strict-transport-security', 'alt-svc',
  ]) {
    const v = h.get(k);
    if (v !== null) out[k] = v;
  }
  return out;
};

const results = [];
for (const spec of specs) {
  const started = Date.now();
  const rec = {
    url: spec.url,
    method: spec.method || 'GET',
    finalUrl: null,
    status: null,
    statusText: null,
    contentType: null,
    contentLength: null,
    bytes: null,
    sha256: null,
    headers: {},
    allHeaders: {},
    savedTo: null,
    ms: null,
    error: null,
  };
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), spec.timeoutMs || 25000);
  try {
    const res = await fetch(spec.url, {
      method: spec.method || 'GET',
      headers: { 'User-Agent': DEFAULT_UA, Accept: '*/*', ...(spec.headers || {}) },
      redirect: 'follow',
      signal: controller.signal,
    });
    rec.finalUrl = res.url;
    rec.status = res.status;
    rec.statusText = res.statusText;
    rec.contentType = res.headers.get('content-type');
    rec.contentLength = res.headers.get('content-length');
    rec.headers = pickHeaders(res.headers);
    rec.allHeaders = Object.fromEntries(res.headers.entries());
    const buf = Buffer.from(await res.arrayBuffer());
    rec.bytes = buf.length;
    rec.sha256 = createHash('sha256').update(buf).digest('hex');
    if (spec.out && !spec.noSave) {
      const target = isAbsolute(spec.out) ? spec.out : resolve(saveRoot, spec.out);
      mkdirSync(dirname(target), { recursive: true });
      writeFileSync(target, buf);
      rec.savedTo = target;
    }
    if (spec.checkFile) {
      try { rec.fileBytes = statSync(spec.checkFile).size; } catch { rec.fileBytes = null; }
    }
  } catch (e) {
    rec.error = String(e && e.message ? e.message : e);
  } finally {
    clearTimeout(timer);
  }
  rec.ms = Date.now() - started;
  results.push(rec);
  console.error(`${rec.status ?? 'ERR'} ${rec.contentType ?? ''} ${rec.bytes ?? ''}B ${rec.url}${rec.error ? ' :: ' + rec.error : ''}`);
}

const json = JSON.stringify(results, null, 2);
if (logPath) {
  mkdirSync(dirname(resolve(logPath)), { recursive: true });
  writeFileSync(logPath, json);
}
process.stdout.write(json + '\n');
