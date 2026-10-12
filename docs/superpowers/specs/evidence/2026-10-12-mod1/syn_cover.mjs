import { readFileSync } from "node:fs";

const SYN = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/assets/douban_synopsis.tsv";
const TSV = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/test/resources/ruling_fixture.tsv";

const syn = new Map();
for (const line of readFileSync(SYN, "utf8").split("\n")) {
  const l = line.replace(/\r$/, "");
  if (!l.trim()) continue;
  const i = l.indexOf("\t");
  if (i < 0) continue;
  const t = l.slice(0, i).trim();
  const d = l.slice(i + 1).trim();
  if (t && !syn.has(t)) syn.set(t, d);
}
console.log("简介总表条目数:", syn.size);

const lines = readFileSync(TSV, "utf8").split("\n");
let sec = "";
const purges = [];
for (const raw of lines) {
  const line = raw.replace(/\r$/, "");
  if (["#rows", "#stats", "#merges", "#purges"].includes(line)) { sec = line; continue; }
  if (line.startsWith("#") || line.trim() === "") continue;
  if (sec === "#purges") {
    const f = line.split("\t");
    purges.push({ title: f[1], year: f[2] === "\\N" ? null : f[2] });
  }
}
let hit = 0, long = 0;
const noSyn = [];
for (const p of purges) {
  const d = syn.get(p.title);
  if (d) { hit++; if (d.length >= 20) long++; } else noSyn.push(p.title + "|" + p.year);
}
console.log("=== 111 条清退 x 简介总表 ===");
console.log("总表里有它:", hit, "| 其中简介>=20字:", long, "| 总表也没有:", noSyn.length);
console.log("总表也查不到的清单:", noSyn.join(" / "));
