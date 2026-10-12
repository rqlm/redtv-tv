import { readFileSync } from "node:fs";

const TSV = "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/test/resources/ruling_fixture.tsv";
const lines = readFileSync(TSV, "utf8").split("\n");
let sec = "";
const purges = [];
for (const raw of lines) {
  const line = raw.replace(/\r$/, "");
  if (["#rows", "#stats", "#merges", "#purges"].includes(line)) { sec = line; continue; }
  if (line.startsWith("#") || line.trim() === "") continue;
  if (sec === "#purges") { const f = line.split("\t"); purges.push({ title: f[1], year: f[2] === "\\N" ? "null" : f[2] }); }
}

// 逐字抄自 VideoNormalizer.kt CATEGORY_PATTERNS（军旅 37 行 / 年代 39-40 行）
const JUNLV = "士兵突击|特战|军魂|王牌部队|顺溜|团长我的团|生死线|火蓝刀锋|鹰隼|垂直打击|蓝军|战旗|战雷|弹孔|号手就位|绝密543|空降兵".split("|");
const NIANDAI = "沂蒙|山海情|功勋|红高粱|横空出世|五星红旗|焦裕禄|孔繁森|谷文昌|雷锋|邓稼先|钱学森|于敏|右玉|高山下的花环|董存瑞|黄继光|邱少云|冰山上的来客|野火春风斗古城".split("|");

function hits(words) {
  const out = [];
  for (const w of words) {
    const m = purges.filter(p => p.title.includes(w));
    if (m.length) out.push(`${w}(${m.length}): ${m.map(x => x.title + "|" + x.year).join(", ")}`);
  }
  return out;
}
for (const [name, ws] of [["军旅", JUNLV], ["年代", NIANDAI]]) {
  const h = hits(ws);
  const titles = new Set();
  ws.forEach(w => purges.forEach(p => { if (p.title.includes(w)) titles.add(p.title + "|" + p.year); }));
  console.log(`=== ${name} 关键词 x 111 条清退：命中 ${h.length} 个词 / 牵动 ${titles.size} 条清退 ===`);
  h.forEach(x => console.log("  " + x));
}
