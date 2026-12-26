import fs from 'node:fs';
const j = JSON.parse(fs.readFileSync('src/test/resources/fixtures/wiki-fengmanlou.json', 'utf8'));
const h = j.parse.text;
const i = h.indexOf('欢迎来到');
console.log('index', i);
console.log(h.slice(Math.max(0, i - 900), i + 300));
