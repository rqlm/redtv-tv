import { DatabaseSync } from 'node:sqlite';
import { readFileSync, writeFileSync } from 'node:fs';

const ASSET = process.argv[2];
const TSV = process.argv[3];
const OUT = process.argv[4];

const db = new DatabaseSync(ASSET, { readOnly: true });
const live = db.prepare('SELECT title FROM tb_video WHERE deleted = 0 AND status = 1').all();
db.close();
const textbook = new Set(live.map((r) => String(r.title || '').trim()).filter(Boolean));

const rows = readFileSync(TSV, 'utf8').trim().split('\n').slice(1).map((ln) => {
  const c = ln.split('\t');
  return { id: c[0], title: c[1].trim(), year: c[2], type: c[3], score: c[4], reason: c[5], dropped: c[6] === '1' };
}).filter((r) => r.dropped);

const isDigit = (r) => /^[0-9]+$/.test(r.reason);
const A = rows.filter((r) => textbook.has(r.title));
const B = rows.filter((r) => !textbook.has(r.title) && isDigit(r));
const C = rows.filter((r) => !textbook.has(r.title) && !isDigit(r));

console.log('flagged total =', rows.length);
console.log('A 逐字命中教材正样本(已知误杀) =', A.length);
console.log('B 命中片段是纯数字(年份后缀假信号) =', B.length);
console.log('C 既非教材正样本也非数字命中(真正要人审) =', C.length);
console.log('A∩数字命中 =', rows.filter((r) => textbook.has(r.title) && isDigit(r)).length);

const md = ['# Q6 不保留清单分桶（复审线 score >= 0.90）\n',
  '',
  '| 桶 | 判据 | 条数 |', '|---|---|---|',
  `| A | 题名逐字等于预置库活条目＝模型自己的正样本（回测 0.90 档「误杀 52」同一批） | ${A.length} |`,
  `| B | 命中片段是纯数字＝题名里带着年份后缀，模型把"20"当成了非红证据 | ${B.length} |`,
  `| C | 既不在 A 也不在 B＝真正需要你逐条看的 | ${C.length} |`,
  '',
  `## C 桶明细（${C.length} 条，分数降序）`, '',
  '| id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |', '|---|---|---|---|---|---|',
  ...C.map((r) => `| ${r.id} | ${r.title} | ${r.year} | ${r.type} | ${r.score} | \`${r.reason}\` |`),
  '',
  `## A 桶明细（${A.length} 条·已知误杀，不该由模型处置）`, '',
  '| id | 题名 | 分数 | 命中片段 |', '|---|---|---|---|',
  ...A.map((r) => `| ${r.id} | ${r.title} | ${r.score} | \`${r.reason}\` |`),
  '',
  `## B 桶明细（${B.length} 条·年份后缀造成的假信号）`, '',
  '| id | 题名 | 分数 | 命中片段 |', '|---|---|---|---|',
  ...B.map((r) => `| ${r.id} | ${r.title} | ${r.score} | \`${r.reason}\` |`),
  ''].join('\n');
writeFileSync(OUT, md, 'utf8');
console.log('written =', OUT);
