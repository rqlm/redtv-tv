import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";

const DB = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/assets/redtv.db";
const SYN = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/assets/douban_synopsis.tsv";

const syn = new Set();
for (const line of readFileSync(SYN, "utf8").split("\n")) {
  const l = line.replace(/\r$/, "");
  const i = l.indexOf("\t");
  if (i > 0) syn.add(l.slice(0, i).trim());
}
const db = new DatabaseSync(DB, { readOnly: true });
const alive = db.prepare("SELECT title, description FROM tb_video WHERE deleted = 0 AND status = 1").all();
const tomb = db.prepare("SELECT title, description FROM tb_video WHERE deleted = 1").all();

const rate = (rs) => {
  const hit = rs.filter(r => syn.has(String(r.title).trim())).length;
  const noDesc = rs.filter(r => String(r.description ?? "").trim().length < 20).length;
  return `总数 ${rs.length} | 简介总表命中 ${hit} (${(hit * 100 / rs.length).toFixed(0)}%) | 自身缺简介 ${noDesc}`;
};
console.log("活条目:", rate(alive));
console.log("墓碑  :", rate(tomb));

// 墓碑里按"有没有简介"分两堆，看它们各自是否命中片单（片单命中≈红色题材）
const tHas = tomb.filter(r => String(r.description ?? "").trim().length >= 20);
const tNo = tomb.length - tHas.length;
const hitHas = tHas.filter(r => syn.has(String(r.title).trim())).length;
console.log(`墓碑有简介 ${tHas.length} 条，其中命中片单 ${hitHas} | 墓碑无简介 ${tNo} 条`);
