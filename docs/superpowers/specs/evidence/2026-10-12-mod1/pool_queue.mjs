import { DatabaseSync } from "node:sqlite";
import { readFileSync, writeFileSync } from "node:fs";

const ROOT = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/";
const norm = (s) => (s || "").toLowerCase().replace(/[^0-9a-z一-鿿]/g, "");
const clip = (s, n) => (s || "").replace(/\s+/g, " ").replace(/&quot;/g, '"').trim().slice(0, n);

// 从源码取 TITLE_BLACKLIST 的真实正则（剥掉注释块，拼接字符串字面量）
const kt = readFileSync(ROOT + "app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt", "utf8");
const start = kt.indexOf("TITLE_BLACKLIST = Regex(");
const seg = kt.slice(start + "TITLE_BLACKLIST = Regex(".length, kt.indexOf("FOREIGN_AREA = Regex", start));
const lits = [...seg.replace(/\/\*[\s\S]*?\*\//g, "").matchAll(/"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1]);
const pattern = lits.join("");

const syn = new Map();
for (const line of readFileSync(ROOT + "app/src/main/assets/douban_synopsis.tsv", "utf8").split("\n")) {
  if (!line.trim()) continue;
  const k = line.split("\t");
  if (k[0]) syn.set(norm(k[0]), k[1] || "");
}
const list = new Map();
for (const f of ["douban_doulist_2800791.csv", "douban_doulist_108592425.csv"]) {
  const lines = readFileSync(ROOT + "app/src/main/assets/" + f, "utf8").split("\n").filter((l) => l.trim());
  for (const line of lines.slice(1)) {
    const m = line.match(/^"([^"]*)","(\d{4})"/);
    if (m) list.set(norm(m[1]), m[2]);
  }
}

const db = new DatabaseSync(ROOT + "app/src/main/assets/redtv.db", { readOnly: true });
const eps = new Map();
for (const r of db.prepare("SELECT video_id, MAX(episode_index) m FROM tb_play_line WHERE deleted=0 GROUP BY video_id").all()) {
  eps.set(r.video_id, Number(r.m) || 0);
}
const live = db.prepare("SELECT id,title,year,description FROM tb_video WHERE deleted=0 AND status=1 ORDER BY id").all();
const tombs = db.prepare("SELECT id,title,year,description FROM tb_video WHERE deleted=1 ORDER BY id").all();

const rows = [];
const A = new Set([1089, 1091, 237]);
for (const r of live) if (A.has(r.id)) rows.push({ pool: "A", ...r });
for (const r of tombs) {
  if (!(r.description || "").trim()) continue;
  const nt = norm(r.title);
  if (list.has(nt) || syn.has(nt)) rows.push({ pool: "C", ...r });
}

const re = new RegExp(pattern);
const out = ["pool\tid\ttitle\tyear\tform\tepisodes\tblacklist\tsynmatch\tdoublist_year\tindb\tondouban"];
const stat = { blacklisted: 0, single: 0, multi: 0 };
for (const q of rows) {
  const nt = norm(q.title);
  const sd = syn.get(nt) || "";
  const sm = sd ? (sd.slice(0, 24) === (q.description || "").slice(0, 24) ? "同" : "不同") : "总表无";
  let bl = "";
  const m = re.exec(q.title);
  if (m) { bl = m[0]; stat.blacklisted++; }
  const e = eps.get(q.id) || 0;
  const form = e <= 1 ? "单集" : "多集";
  stat[e <= 1 ? "single" : "multi"]++;
  out.push([q.pool, q.id, q.title, q.year || "?", form, e, bl, sm, list.get(nt) || "", clip(q.description, 240), clip(sd, 240)].join("\t"));
}
writeFileSync("C:/tmp/mod1/queue.tsv", out.join("\n") + "\n", "utf8");
console.log("rows:", rows.length, JSON.stringify(stat));
