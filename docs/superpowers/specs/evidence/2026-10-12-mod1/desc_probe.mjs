import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";

const DB = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/assets/redtv.db";
const TSV = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/test/resources/ruling_fixture.tsv";

const db = new DatabaseSync(DB, { readOnly: true });
const cols = db.prepare("PRAGMA table_info(tb_video)").all().map(r => r.name);
console.log("tb_video cols:", cols.join(","));

const descCol = ["description", "desc", "blurb", "brief"].find(c => cols.includes(c));
console.log("descCol =", descCol);

const lines = readFileSync(TSV, "utf8").split("\n");
let sec = "";
const purges = [];
for (const raw of lines) {
  const line = raw.replace(/\r$/, "");
  if (["#rows", "#stats", "#merges", "#purges"].includes(line)) { sec = line; continue; }
  if (line.startsWith("#") || line.trim() === "") continue;
  if (sec === "#purges") {
    const f = line.split("\t");
    purges.push({ id: f[0], title: f[1], year: f[2] === "\\N" ? null : f[2] });
  }
}
console.log("purge rows:", purges.length);

const q = db.prepare(`SELECT id, title, year, deleted, status, ${descCol} AS d FROM tb_video WHERE title = ?`);
let matched = 0, noRow = 0, withDescLong = 0, withDescShort = 0, emptyDesc = 0;
const missing = [];
for (const p of purges) {
  const rows = q.all(p.title).filter(r => ((r.year ?? null) + "") === ((p.year ?? null) + ""));
  if (rows.length === 0) { noRow++; missing.push(p.title + "|" + p.year); continue; }
  matched++;
  const d = String(rows[0].d ?? "").trim();
  if (d.length === 0) emptyDesc++;
  else if (d.length >= 20) withDescLong++;
  else withDescShort++;
}
console.log("=== 111 条清退在预置库里的简介可得率 ===");
console.log("命中行:", matched, "| 库里查不到:", noRow);
console.log("简介>=20字:", withDescLong, "| 简介<20字:", withDescShort, "| 无简介:", emptyDesc);
if (missing.length) console.log("查不到的样例:", missing.slice(0, 8).join(" / "));

const alive = db.prepare(`SELECT ${descCol} AS d FROM tb_video WHERE deleted = 0 AND status = 1`).all();
const tomb = db.prepare(`SELECT ${descCol} AS d FROM tb_video WHERE deleted = 1`).all();
const cnt = (rs) => rs.filter(r => String(r.d ?? "").trim().length >= 20).length;
console.log("=== 对照 ===");
console.log("活条目:", alive.length, "其中简介>=20字:", cnt(alive));
console.log("墓碑:", tomb.length, "其中简介>=20字:", cnt(tomb));
