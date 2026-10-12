# SRC-5 内置价值重评 执行计划（19 站四维重排）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 只按四维——① 过滤后可入库影视数 ② 与现有活条及站间重叠 ③ 线路真 m3u8 比例 ④ 播放速度——对生产名册 19 站重排座次，产出重排表 + 报告，并附 SRC-6（同族定主/备）可直接消费的数据节。

**Architecture:** 全链路离线计算 + 串行网络测量，零生产代码改动。① 已由 SRC-4 数据算出（filter_rank 两份）；② 用预置库 dedup_key 精确匹配（绕开 Perl 无繁转简的缺口）+ 站间题名两两矩阵（指纹重叠已有 clone 版）；③④ 合并为一个串行探针批：每站 6 样本先判真 m3u8（直连 / 页内提取 / `/play/`+`index.m3u8` 救回 / share 壳 / JPEG / 死链），再从验证过的清单取首分片实测 TTFB + 吞吐。全部产物落 `C:/tmp/src5/`，最终计划与报告落 `redtv-tv/docs/superpowers/plans/`。

**Tech Stack:** Perl（本地计算，沿用 SRC-4 的 need1011 脚本约定）、sqlite3.exe（platform-tools 自带）、curl（串行网络批，git-bash）、awk/bash。

**Spec:** 用户立单原话——「内置价值重评：去掉'搜索通道'这一维，按过滤后数量/重叠/线路可播/播放速度重排」「不需要接口支持搜索 不要以这个理由把接口失败掉」（#208 SRC-3 已更正为"仪器错+7站确实不可搜"，该维度本任务整体弃用）。

---

## Global Constraints

以下为逐条用户裁定与仓库约束，每个 Task 均隐含包含：

1. **去掉"搜索通道"维度**：不以接口是否支持搜索作为任何评判理由（用户立单原话）。报告不得出现"不可搜索"降权。
2. **网络测量一律串行**（AGENTS.md：批量拉源站一律串行）；被测源站只做只读 GET，不写、不注册、不采集。
3. **零生产代码改动**：本任务不碰 `redtv-tv/app/` 任何文件、不动词表、不动设备库；产出仅文档（计划+报告，提交入库）与临时数据（`C:/tmp/src5/`，不提交）。
4. **樱花 500 页封顶**：sweep 时生产窗口为 2089 页，其 ① 数字是**下限**。不重扫，报告中该行必须带星标注记。
5. **红线 classify() 不可离线重放**：SRC-4 sweep 未采 desc/type_name/area，① 口径 = 四个词表闸门（TITLE_BLACKLIST / NEGATIVE_TITLE / SPORT_TITLE / TRAILER_TITLE），与 SRC-4 同口径；报告注明"简介兜底与'战争'抢判不在其中"。
6. **战争片不是生产候选**（CategoryScope.candidateTypes 只有国产剧族五名 + t=0）→ ① 主口径 = 族分类集（idx + guo）；全量集（+war_items）仅作参照列。
7. **库基线（2026-10-12 现查）**：asset `redtv.db` 1345 行 / **879 活**（dedup_key 覆盖率 879/879，唯一索引在）；设备 `dev2_post_v69.db` 1765 / **1297 活**（参照）。用户立单时说的"876 活条"以现查数为准。
8. **git**：提交用 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`；不 push、不打 tag。
9. 汇报一律中文；样本量、口径、缺口全部写进报告，不隐藏。

## 落地状态表（动手前必读）

| 环节 | 状态 | 产物 |
|---|---|---|
| 侦察：四维口径定案 | ✅ 2026-10-12 | 本文件"取证结论"节 |
| ① 过滤后数量（主口径·族集） | ✅ 已算 | `C:/tmp/need1011/filter_rank_family.out` |
| ① 过滤后数量（参照·全量集） | ✅ 已算 | `C:/tmp/need1011/filter_rank_composite.out` |
| ② 指纹重叠（站间·族集） | ✅ 已算 | `C:/tmp/need1011/clone_out_final.tsv` |
| ② 库重叠（dedup_key）+ 站间题名矩阵 | ✅ Task 1 | `C:/tmp/src5/overlap_db.tsv`、`overlap_matrix.tsv` |
| ③ 线路真 m3u8 比例（19 站） | ✅ Task 2 | `C:/tmp/src5/line_probe.tsv`（15 站 100%、茅台 83%、3 站 share 壳 0%；95 条 m3u8 正文） |
| ④ 播放速度（首分片 TTFB+吞吐） | ✅ Task 3 | `C:/tmp/src5/speed.tsv`（15 站有值：3 分片/站；樱花 3 条 SSL rc=35 无值；暴风/茅台各 1 条 stall 下限读数） |
| 重排表 + 报告 + 提交 | ✅ Task 4 | `rerank.tsv`（1bc13bc6…，19 行）+ 报告 md（六节）+ 提交（见 git log，不 push） |

## 取证结论（动手前必读）

**数据地形（need1011，均为 6 列 TSV：标题 / 年份 / 站点 / 播放来源 / 集数 / 首URL，每页 20 条）：**
- `idx/*.tsv` 共 100,371 行（33 个 job，**部分文件为 0 行**：樱花_2 / 闪电_2 / 非凡_2 / 魔都_8 …，脚本必须 `-s` 守卫）+ `guo_items.tsv` 26,050 + `war_items.tsv` 8,614 = 135,035 行（与 finish.log 对账一致）。
- 采样脚本对文件列表 `idx/*.tsv guo_items.tsv` 一视同仁；war 不进样本（非生产候选）。

**① 主口径（族集）原表**（`filter_rank_family.out`，19 站）：

| 站(sweep名) | 扫到条 | 词表拦 | 拦后剩 | 拦后去重 |
|---|---|---|---|---|
| 樱花 | 10000 | 1185 | 8815 | 8799 ★ |
| 暴风 | 9023 | 502 | 8521 | 8519 |
| 闪电 | 8549 | 453 | 8096 | 8092 |
| 最大 | 8518 | 451 | 8067 | 8061 |
| 非凡 | 8336 | 442 | 7894 | 7892 |
| 无尽 | 8340 | 447 | 7893 | 7890 |
| 电影天堂 | 8141 | 432 | 7709 | 7706 |
| 茅台 | 7848 | 417 | 7431 | 7391 |
| 光速 | 6894 | 386 | 6508 | 6497 |
| 金鹰新域 | 6890 | 386 | 6504 | 6495 |
| 虎牙 | 6886 | 386 | 6500 | 6489 |
| 红牛 | 6883 | 385 | 6498 | 6494 |
| 火狐 | 6869 | 384 | 6485 | 6485 |
| 极速 | 6816 | 381 | 6435 | 6424 |
| 天涯 | 4888 | 260 | 4628 | 4627 |
| 魔都 | 4831 | 297 | 4534 | 4527 |
| 量子新域 | 4542 | 242 | 4300 | 4300 |
| 百度 | 1443 | 66 | 1377 | 1377 |
| 索尼 | 724 | 36 | 688 | 688 |

★ 樱花下限。参照口径（+war_items，`filter_rank_composite.out`）仅作报告附表，不入综合分。

**② 已算部分**（`clone_out_final.tsv`，URL 路径指纹：date段+≥8位 alnum id 前 8 字符）：
- 同后端对：闪电↔最大 8420/98%、闪电↔无尽 6616/79%、最大↔无尽 6623/79%、闪电↔索尼 656/90%、最大↔索尼 654/90%、**金鹰新域↔虎牙 6868/99%**；弱对（不同后端少量交集）：非凡↔电影天堂 1092/14%、非凡↔量子新域 666/15%、电影天堂↔量子新域 656/15%；无尽↔索尼 5/0%。
- 独立后端（无任何成对）：樱花 / 火狐 / 茅台 / 暴风 / 极速 / 红牛 / 光速 / 天涯 / 魔都 / 百度。

**③ 已知形态**（`shape.tsv`，每站 3 页 URL 形态统计）：
- 直连 m3u8 100%：天涯 / 无尽 / 暴风 / 最大 / 樱花 / 百度 / 索尼 / 虎牙 / 闪电 / 魔都；
- 直连 + `/play/` 页 50/50：光速 / 极速 / 火狐 / 红牛 / 金鹰新域；
- 直连 + `/share/` 页 50/50：电影天堂 / 茅台 / 量子新域 / 非凡。
- 已有 `line_quality.tsv` 只 24 样本 / 约 9 站（缺口大）→ ③ 必须全量重测 19 站，旧文件仅作样例判据参考：
  - 金鹰新域 `…/play/<token>/index.m3u8` → 206 + `#EXTM3U`（**可播**）；
  - 量子新域 `…/share/<hex>` → 200 + HTML 壳、m3u8=0（**不可直取**，需页内提取复核）；
  - 光速 `v.gsuus.com/play/<token>` → 200 + HTML（旧批未做页内提取，本批补）；
  - 无尽 `s1.letvoss.com/share/…` → 302（旧批未跟随；本批加 `-L` 跟随再判）。

**站名映射（数据文件用 sweep 名，报告用生产名 roster=DataInitializer.DEFAULT_SOURCES）：**

| sweep 名 | 生产名 | 关系 |
|---|---|---|
| 非凡 | 至臻非凡 | api.ffzyapi.com vs cj.ffzyapi.com——同 ffzy 家族、子域不同 |
| 电影天堂 | 天堂资源 | 同 URL（caiji.dyttzyapi.com） |
| 量子新域 | 量子资源 | lzizy1.com vs cj.lziapi.com——同量子家族、子域不同 |
| 金鹰新域 | 金鹰资源 | 同 URL（jinyingzy.com） |
| 其余 15 站 | +"资源"后缀 | 同 URL |

**库基线**：见 Global Constraints 第 7 条（asset 879 活全有 dedup_key）。`lib_all.tsv`（1087 行 = 879 活 + 208 墓碑）是 SRC-4 时点的抽取，② 一律以**现查 DB** 为准。

**已知缺口（报告注记，不在本任务补齐）**：t=0 全站混排贡献未测（sweep 只扫族分类）；红线 classify 的简介/分类名维度不可离线重放；速度单机单轮、UA 为浏览器值而非 App okhttp 值；② 的 sweep 侧 norm 无繁转简（源站题名绝大多数简体，误差按略偏松计，与 SRC-4 同注）。

---

### Task 1: ② 库重叠计算 + 站间题名矩阵

**Files:**
- Create: `C:/tmp/src5/overlap_db.pl`、`C:/tmp/src5/overlap_matrix.pl`（计算脚本）
- Create outputs: `C:/tmp/src5/live_keys_asset.txt`、`live_keys_device.txt`、`overlap_db.tsv`、`overlap_db_detail.tsv`、`overlap_matrix.tsv`
- 不提交（临时证据，报告登记路径+md5）

**Interfaces:**
- Consumes: `C:/tmp/need1011/{idx/*.tsv, guo_items.tsv, words_*.txt}`；asset `redtv/bin…/assets/redtv.db`；设备 `C:/tmp/dev2/dev2_post_v69.db`
- Produces（供 Task 4）：`overlap_db.tsv` 列 = `site / 拦后去重 / 库key命中 / 库名命中 / 库命中合 / 估算新条 / 新颖率 / 设备key命中 / 设备名命中`；`overlap_matrix.tsv` 长表列 = `siteA / siteB / ovKey(n|y) / ovTit(n) / minBase / pct`；`overlap_db_detail.tsv` = 命中明细（site/title_norm/year/4 个命中位）

- [x] **Step 1: 导出两库活条 dedup_key 集**

```bash
SQ="C:/Users/Administrator/AppData/Local/Android/Sdk/platform-tools/sqlite3.exe"
cd /c/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c
"$SQ" redtv-tv/app/src/main/assets/redtv.db \
  "SELECT dedup_key FROM tb_video WHERE deleted=0 AND dedup_key IS NOT NULL AND dedup_key<>'' ORDER BY 1;" \
  > C:/tmp/src5/live_keys_asset.txt
"$SQ" C:/tmp/dev2/dev2_post_v69.db \
  "SELECT dedup_key FROM tb_video WHERE deleted=0 AND dedup_key IS NOT NULL AND dedup_key<>'' ORDER BY 1;" \
  > C:/tmp/src5/live_keys_device.txt
wc -l C:/tmp/src5/live_keys_asset.txt C:/tmp/src5/live_keys_device.txt
```
Expected: 879 与 1297（2026-10-12 已预查覆盖率 100%；对上再继续，对不上先停查因）。

- [x] **Step 2: 写 `overlap_db.pl`**（词表与 norm 从 filter_rank.pl 逐字拷，保证 ① 与 ② 同口径）

```perl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');

my @words;
for my $f (qw(words_TITLE_BLACKLIST.txt words_NEGATIVE_TITLE.txt words_SPORT_TITLE.txt words_TRAILER_TITLE.txt)) {
  open my $W, '<:encoding(UTF-8)', $f or die "$f: $!";
  while (<$W>) { chomp; for my $w (split /\|/) { $w =~ s/^\s+|\s+$//g; push @words, $w if length $w } }
  close $W;
}
my %u; @words = grep { !$u{$_}++ } @words;
my $alt = join('|', map { "(?:$_)" } @words);
my $RE = qr/(?:$alt)/;

sub norm { my $s = shift; $s =~ s/<[^>]*>//g;
  $s =~ s/[\s\x{3000}\x{3010}\x{3011}\[\]()（）《》·、,，.!！?？:：\/\\\-—~']//g; return lc($s); }

sub load_keys {
  my ($f) = @_;
  my (%k, %t);
  open my $F, '<:encoding(UTF-8)', $f or die "$f: $!";
  while (<$F>) {
    chomp; s/\r//g; next unless length;
    $k{$_} = 1;
    my $i = rindex($_, '|');
    $t{ substr($_, 0, $i) } = 1 if $i > 0;
  }
  close $F;
  return (\%k, \%t);
}
my ($kAr, $tAr) = load_keys('C:/tmp/src5/live_keys_asset.txt');
my ($kDr, $tDr) = load_keys('C:/tmp/src5/live_keys_device.txt');
my %kA = %$kAr; my %tA = %$tAr; my %kD = %$kDr; my %tD = %$tDr;

my (%tot, %blocked, %distinct);
for my $f (@ARGV) {
  next unless -s $f;
  open my $F, '<:encoding(UTF-8)', $f or next;
  while (<$F>) {
    chomp; s/\r//g;
    my @c = split /\t/;
    next unless defined $c[2] && defined $c[0];
    my ($site, $title) = ($c[2], $c[0]);
    my $n = norm($title);
    next unless length $n;
    $tot{$site}++;
    if ($n =~ $RE) { $blocked{$site}++ }
    else {
      my $y = defined $c[1] ? $c[1] : ''; $y =~ s/^\s+|\s+$//g;
      $y = '' unless $y =~ /^\d{4}$/;
      $distinct{$site}{$n} = $y;
    }
  }
  close $F;
}

open my $O, '>:encoding(UTF-8)', 'C:/tmp/src5/overlap_db_detail.tsv' or die $!;
print $O "site\ttitle_norm\tyear\tasset_key\tasset_title\tdevice_key\tdevice_title\n";
printf "%-9s %8s %8s %8s %8s %8s %7s %8s %8s\n",
  '站','拦后去重','库key命中','库名命中','库命中合','估算新条','新颖率','设备key','设备名';
for my $s (sort { scalar(keys %{$distinct{$b}||{}}) <=> scalar(keys %{$distinct{$a}||{}}) } keys %tot) {
  my ($ak,$at,$dk,$dt) = (0,0,0,0);
  my $d = $distinct{$s} || {};
  for my $n (keys %$d) {
    my $y = $d->{$n};
    my $keyHit = length($y) && exists $kA{"$n|$y"};
    my $titHit = exists $tA{$n};
    my $dkeyHit = length($y) && exists $kD{"$n|$y"};
    my $dtitHit = exists $tD{$n};
    $ak++ if $keyHit; $at++ if !$keyHit && $titHit;
    $dk++ if $dkeyHit; $dt++ if !$dkeyHit && $dtitHit;
    if ($keyHit || $titHit || $dkeyHit || $dtitHit) {
      print $O join("\t", $s, $n, $y, $keyHit?1:0, $titHit?1:0, $dkeyHit?1:0, $dtitHit?1:0), "\n";
    }
  }
  my $nd = scalar keys %$d;
  my $hit = $ak + $at;
  my $new = $nd - $hit;
  my $rate = $nd ? sprintf("%.1f", 100*$new/$nd) : '-';
  printf "%-9s %8d %8d %8d %8d %8d %7s %8d %8d\n", $s, $nd, $ak, $at, $hit, $new, $rate, $dk, $dt;
}
close $O;
```

- [x] **Step 3: 跑并**对账（拦后去重必须与 filter_rank_family.out 逐站一致）

```bash
cd C:/tmp/need1011
perl C:/tmp/src5/overlap_db.pl idx/*.tsv guo_items.tsv > C:/tmp/src5/overlap_db.tsv
# 对账：把两表的"站+拦后去重"列并排 diff，应零差异（family 表第 5 列=拦后去重）
awk 'NR>1{print $1,$5}' filter_rank_family.out | sort > /tmp/a.txt
awk 'NR>1{print $1,$2}' C:/tmp/src5/overlap_db.tsv | sort > /tmp/b.txt
diff /tmp/a.txt /tmp/b.txt && echo ACCOUNT_OK
```
Expected: `ACCOUNT_OK`（19 站全对上）。对不上 → 先查 norm/词表差异，不继续。

- [x] **Step 4: 抽查 3 例明细**（1 个 key 命中、1 个 title-only 命中、1 个新颖）

```bash
head -5 C:/tmp/src5/overlap_db_detail.tsv
# key 命中例：找一行 asset_key=1 的，去 asset 库核对同 dedup_key 存在且 deleted=0
```
Expected: 命中行能在一个库中查到同 dedup_key；新颖数为 0 的站不应出现（若出现说明全库被覆盖，报告单列）。

- [x] **Step 5: 写 `overlap_matrix.pl`**（站间题名重叠矩阵，两份口径）

```perl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
# 站间题名重叠：kept 集（同词表闸门）归一题名两两求交。n|y 与 n 两种口径。
my @words;
for my $f (qw(words_TITLE_BLACKLIST.txt words_NEGATIVE_TITLE.txt words_SPORT_TITLE.txt words_TRAILER_TITLE.txt)) {
  open my $W, '<:encoding(UTF-8)', $f or die "$f: $!";
  while (<$W>) { chomp; for my $w (split /\|/) { $w =~ s/^\s+|\s+$//g; push @words, $w if length $w } }
  close $W;
}
my %u; @words = grep { !$u{$_}++ } @words;
my $alt = join('|', map { "(?:$_)" } @words);
my $RE = qr/(?:$alt)/;

sub norm { my $s = shift; $s =~ s/<[^>]*>//g;
  $s =~ s/[\s\x{3000}\x{3010}\x{3011}\[\]()（）《》·、,，.!！?？:：\/\\\-—~']//g; return lc($s); }

my (%tit, %key);
for my $f (@ARGV) {
  next unless -s $f;
  open my $F, '<:encoding(UTF-8)', $f or next;
  while (<$F>) {
    chomp; s/\r//g;
    my @c = split /\t/;
    next unless defined $c[2] && defined $c[0];
    my ($site, $n) = ($c[2], norm($c[0]));
    next unless length $n;
    next if $n =~ $RE;
    my $y = defined $c[1] ? $c[1] : ''; $y =~ s/^\s+|\s+$//g;
    $tit{$site}{$n} = 1;
    $key{$site}{"$n|$y"} = 1 if $y =~ /^\d{4}$/;
  }
  close $F;
}
my @s = sort { scalar(keys %{$tit{$b}}) <=> scalar(keys %{$tit{$a}}) } keys %tit;
my %pairs;
for my $i (0 .. $#s) {
  for my $j ($i + 1 .. $#s) {
    my ($a, $b) = ($s[$i], $s[$j]);
    my $ovT = grep { exists $tit{$b}{$_} } keys %{ $tit{$a} };
    next unless $ovT;
    my $ovK = grep { exists $key{$b}{$_} } keys %{ $key{$a} || {} };
    my $mn = (scalar(keys %{$tit{$a}}) < scalar(keys %{$tit{$b}})) ? scalar(keys %{$tit{$a}}) : scalar(keys %{$tit{$b}});
    $pairs{"$a\t$b"} = [$ovK, $ovT, $mn, $mn ? int(100*$ovT/$mn) : 0];
  }
}
print "siteA\tsiteB\tovKey(n|y)\tovTit(n)\tminBase\tpct\n";
for my $k (sort { $pairs{$b}[3] <=> $pairs{$a}[3] || $pairs{$b}[1] <=> $pairs{$a}[1] } keys %pairs) {
  my ($a, $b) = split /\t/, $k;
  printf "%s\t%s\t%d\t%d\t%d\t%d%%\n", $a, $b, @{ $pairs{$k} };
}
```

- [x] **Step 6: 跑矩阵并**交叉验证 clone 已知对**

```bash
cd C:/tmp/need1011
perl C:/tmp/src5/overlap_matrix.pl idx/*.tsv guo_items.tsv > C:/tmp/src5/overlap_matrix.tsv
grep -E "闪电.*最大|闪电.*无尽|金鹰新域.*虎牙" C:/tmp/src5/overlap_matrix.tsv
```
Expected: 三对上榜且 `ovTit` 高（≥70% 量级）。若指纹 98% 而题名重叠明显偏低 → 报告注明"同后端目录不同"，不掩盖。

- [x] **Step 7: 记录产物 md5**（供 Task 4 报告登记）

```bash
md5sum C:/tmp/src5/overlap_db.tsv C:/tmp/src5/overlap_matrix.tsv >> C:/tmp/src5/md5s.txt
```

**执行取证（2026-10-12，全通过）：**
- 对账：`ACCOUNT_OK`——19 站拦后去重与 `filter_rank_family.out` 第 5 列零差异
- 闭环抽查：detail 中（asset_key=1）`光速/巨浪2015`、`孤战迷城2024`、`二炮手2014` 在 asset 与设备库双侧 dedup_key 实查存在且 deleted=0；title-only 例 `樱花/与狼共舞2025`（该年版为墓碑）题名在 asset 库有活条（2012 版）
- 无零新颖站（估算新条最少 683=索尼）
- 交叉验证 clone 已知对：闪电↔最大（矩阵 99% / clone 98%）、金鹰新域↔虎牙（99% / 99%）一致 ✓；闪电↔无尽 矩阵 97% vs clone 79%——分母口径不同（题名集 vs 可识别指纹集），非内容差异，报告注明
- 新发现（供报告 + SRC-6）：光速/红牛/虎牙/火狐/极速/金鹰新域六站题名 99% 同池（《101次抢婚》等 6871/6883 交集）；但 URL token 各自独立（光速 `PdyMzyWd` vs 红牛 `7ax9yxrb`，域 gsuus vs bfvvs），仅金鹰↔虎牙 token 共享 99%。「元数据池」与「线路分发」须分两层陈述
- 樱花 `wd=` 搜索被 WAF 403（`yhzy_wd1.json` 取证），col5 语义未钉——报告只写标题级构成证据，不声称列义
- 中文 SQL 抽查须走 UTF-8 文件 `.read`（内联传参会被命令行编码搅乱，见 `C:/tmp/src5/qa.sql`）
- 产物行数：overlap_db 19 行+头 / detail 11,278 命中 / matrix 171 对 / keys 879 与 1297；md5 见 `C:/tmp/src5/md5s.txt`

---

### Task 2: ③ 线路真 m3u8 比例探针批（19 站 × 6 样本，串行）

**Files:**
- Create: `C:/tmp/src5/pick_samples.pl`、`C:/tmp/src5/probe_sites.sh`、`C:/tmp/src5/probe_sum.pl`
- Create outputs: `C:/tmp/src5/samples.tsv`、`line_probe_raw.tsv`、`line_probe.tsv`、`manifest.tsv`、`m3u8/*.m3u8`、`probe.log`

**Interfaces:**
- Consumes: `C:/tmp/need1011/{idx/*.tsv, guo_items.tsv}`（6 列 TSV，col3=站点名、col5=集数、col6=首URL）
- Produces（供 Task 3/4）：`manifest.tsv` 列 = `site / title / m3u8_url / 文件名`（只有验证过 `#EXTM3U` 的才进）；`line_probe.tsv` 列 = `site / 样本数 / direct / rescued / jpeg / dead / share壳 / 其他html / 真m3u8率`

- [x] **Step 1: 写 `pick_samples.pl`**（每站 6 条等距样本，URL 去重，确定性可复现）

```perl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
my (%rows, %seen);
for my $f (@ARGV) {
  next unless -s $f;
  open my $F, '<:encoding(UTF-8)', $f or next;
  while (<$F>) {
    chomp; s/\r//g;
    my @c = split /\t/;
    next unless @c >= 6;
    my ($t, $y, $site, $src, $eps, $url) = @c;
    next unless length($t // '') && length($site // '') && length($url // '');
    next if $seen{"$site|$url"}++;
    push @{ $rows{$site} }, [$t, $y, $src, $url];
  }
  close $F;
}
print "site\ttitle\tyear\tsource\turl\n";
for my $s (sort keys %rows) {
  my @r = @{ $rows{$s} };
  my %pick;
  for my $i (0 .. 5) { $pick{ int($i * $#r / 5) } = 1 }
  for my $p (sort { $a <=> $b } keys %pick) {
    print join("\t", $s, @{ $r[$p] }), "\n";
  }
}
```

- [x] **Step 2: 生成样本并核对 19 站 6 条**

```bash
cd C:/tmp/need1011
perl C:/tmp/src5/pick_samples.pl idx/*.tsv guo_items.tsv > C:/tmp/src5/samples.tsv
tail -n +2 C:/tmp/src5/samples.tsv | cut -f1 | uniq -c
```
Expected: 19 个站名各 6 行（个别站 URL 少的允许少于 6，需肉眼记下）。

- [x] **Step 3: 写 `probe_sites.sh`**（串行；只读 GET；判定链：直连 → 页内提取 → `/play/`+index.m3u8 → 分类落桶）

```bash
#!/bin/bash
# ③ 线路真 m3u8 比例：每站 6 样本，串行。只读 GET，绝不写。
UA="Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
D=C:/tmp/src5
mkdir -p "$D/m3u8"
> "$D/line_probe_raw.tsv"; > "$D/manifest.tsv"; > "$D/probe.log"
i=0
tail -n +2 "$D/samples.tsv" | while IFS=$'\t' read -r site title year src url; do
  i=$((i+1))
  body="$D/tmp.body"; hdr="$D/tmp.hdr"
  rm -f "$body" "$hdr"
  code=$(curl -sS -m 20 --ssl-no-revoke -L --max-redirs 5 --max-filesize 3000000 \
    -A "$UA" -D "$hdr" -o "$body" -w "%{http_code}" "$url" 2>"$D/tmp.err"); rc=$?
  ct=$(grep -i '^content-type:' "$hdr" 2>/dev/null | tr -d '\r' | cut -d' ' -f2- | head -1)
  verdict=""; m3u8url=""
  if [ "$(head -c 7 "$body" 2>/dev/null)" = "#EXTM3U" ]; then
    verdict=direct_m3u8; m3u8url="$url"; cp "$body" "$D/tmp.m3u8"
  elif [ "$(xxd -p -l 2 "$body" 2>/dev/null | tr -d '\n')" = "ffd8" ]; then
    verdict=jpeg
  elif [ "$rc" != "0" ] || [ "${code:0:1}" != "2" ]; then
    verdict=dead
  else
    hit=$(grep -aoE "https?://[^\"'<> ]+\.m3u8[^\"'<> ]*" "$body" 2>/dev/null | head -1)
    if [ -n "$hit" ]; then
      curl -sS -m 20 --ssl-no-revoke -L -A "$UA" -o "$D/tmp.m3u8" "$hit" 2>/dev/null
      [ "$(head -c 7 "$D/tmp.m3u8" 2>/dev/null)" = "#EXTM3U" ] && { verdict=rescued_page; m3u8url="$hit"; }
    fi
    if [ -z "$verdict" ] && [[ "$url" == */play/* ]]; then
      au="${url%/}/index.m3u8"
      curl -sS -m 20 --ssl-no-revoke -L -A "$UA" -o "$D/tmp.m3u8" "$au" 2>/dev/null
      [ "$(head -c 7 "$D/tmp.m3u8" 2>/dev/null)" = "#EXTM3U" ] && { verdict=rescued_append; m3u8url="$au"; }
    fi
    if [ -z "$verdict" ]; then
      case "$url" in */share/*) verdict=share_shell;; *) verdict=html_nom3u8;; esac
    fi
  fi
  if [ -n "$m3u8url" ]; then
    fn=$(printf "%s_%03d.m3u8" "$site" "$i")
    cp "$D/tmp.m3u8" "$D/m3u8/$fn"
    printf "%s\t%s\t%s\t%s\n" "$site" "$title" "$m3u8url" "$fn" >> "$D/manifest.tsv"
  fi
  printf "%s\t%d\t%s\t%s\t%s\t%.90s\t%s\n" "$site" "$i" "$verdict" "$code" "${ct:-?}" "$url" "$m3u8url" >> "$D/line_probe_raw.tsv"
  echo "[$(date +%H:%M:%S)] $i/$(($(wc -l < "$D/samples.tsv"))) $site $verdict" >> "$D/probe.log"
  sleep 0.3
done
echo PROBE_DONE >> "$D/probe.log"
```

- [x] **Step 4: 后台串行跑，盯 `probe.log` 到 `PROBE_DONE`**

```bash
bash C:/tmp/src5/probe_sites.sh
```
Expected: ~114 条样本、约 10-30 分钟。预算：每 URL ≤ 3 次请求（本体+页内 m3u8 验证+append 验证）。中途 `tail C:/tmp/src5/probe.log` 看进度。

- [x] **Step 5: 写 `probe_sum.pl` 汇总 + 样例判据回归**

```perl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
my (%v, %n);
open my $F, '<:encoding(UTF-8)', 'C:/tmp/src5/line_probe_raw.tsv' or die $!;
while (<$F>) {
  chomp; s/\r//g; my @c = split /\t/;
  my ($site, $verdict) = ($c[0], $c[2]);
  $v{$site}{$verdict}++; $n{$site}++;
}
close $F;
print "site\tn\tdirect\trescued\tjpeg\tdead\tshare_shell\thtml_nom3u8\tm3u8_rate\n";
for my $s (sort { $n{$b} <=> $n{$a} } keys %n) {
  my $d = $v{$s}{direct_m3u8} // 0;
  my $r = ($v{$s}{rescued_page} // 0) + ($v{$s}{rescued_append} // 0);
  my $rate = $n{$s} ? sprintf("%.0f%%", 100*($d+$r)/$n{$s}) : '-';
  printf "%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%s\n", $s, $n{$s}, $d, $r,
    $v{$s}{jpeg}//0, $v{$s}{dead}//0, $v{$s}{share_shell}//0, $v{$s}{html_nom3u8}//0, $rate;
}
```
```bash
perl C:/tmp/src5/probe_sum.pl > C:/tmp/src5/line_probe.tsv
cat C:/tmp/src5/line_probe.tsv
grep -E "金鹰新域|量子新域|光速" C:/tmp/src5/line_probe_raw.tsv
```
Expected（回归判据）：金鹰新域样本里应有 `rescued_append` 或 `direct_m3u8`；量子新域 `/share/` 样本不应凭空出现 m3u8（若出现页内提取成功反而是新证据，如实记）；光速 `/play/` 样本本轮补做页内提取，给出定论。任何与旧批（line_quality.tsv）矛盾的行，raw 文件里有 code/ct 可复核，不猜。

- [x] **Step 6: 记录 md5**

```bash
md5sum C:/tmp/src5/line_probe.tsv C:/tmp/src5/line_probe_raw.tsv >> C:/tmp/src5/md5s.txt
```

**执行取证（2026-10-12，全通过）：**
- 样本：114 条（19 站×6），`samples.tsv` 115 行（含头）；探针 114/114 完成（`probe.log` 尾部 `PROBE_DONE`）
- 有效 m3u8：89 条初判 + 暴风 6 条仪器差修正 = **95 条**入 `manifest.tsv` 与 `m3u8/`（95 文件一一对应）
- 结果：**15 站 100%**（暴风/金鹰新域/最大/樱花/极速/索尼/闪电/天涯/百度/光速/无尽/红牛/火狐/虎牙/魔都）；茅台 83%（1/6 `dead` 502 `vodcnd08.uvjtih.cn/20251014/oou546y1`）；电影天堂、量子新域、非凡 0%（18/18 全 `share_shell`）
- 回归判据：金鹰新域 ✓（2 direct+4 rescued_page）；量子新域 ✓（6/6 share_shell，无凭空 m3u8）；光速 `/play/` 定论 ✓（1 direct+5 rescued_page）。注：`rescued_append` 桶全库为 0——凡可 append 的 `/play/` 页均被「页内提取」先命中，两桶等效，金鹰/光速的"应有 rescued_append"由 rescued_page 兑现
- **暴风中文路径仪器差（修正）**：URL 含中文路径（「第01集」「HD国语」），curl 原样发送 UTF-8 字节 → 404；百分号编码 → 200。app 播放器（OkHttp HttpUrl）自动编码，故 app 语义下不受影响。6 条全部重测 `code=200` + `ct=application/vnd.apple.mpegurl` + `head=#EXTM3U`（正文均含 EXTINF 分片，620–1666 行）；判 dead 原版留档 `line_probe_raw.pre_cjkfix.tsv`；修正链脚本 `baofeng_reextract.pl`（生成编码 URL 表）→ `baofeng_apply.pl`（重写 raw + 生成 manifest 追加块）
- 与旧批（line_quality.tsv）矛盾行（暴风 0%、金鹰 append 桶空、光速 /play/）全部在本轮 code/ct/正文层面复核定性，未猜
- md5 已登记：`line_probe.tsv`（377d060a…）、`line_probe_raw.tsv`（14964337…）、`line_probe_raw.pre_cjkfix.tsv`（31d0508f…）、`baofeng_reextract.pl`（56fa5ffd…）、`baofeng_apply.pl`（a20ac5ab…），见 `C:/tmp/src5/md5s.txt`

---

### Task 3: ④ 播放速度实测（依赖 Task 2 的 manifest）

**Files:**
- Create: `C:/tmp/src5/seg_url.pl`、`C:/tmp/src5/speed_probe.sh`、`C:/tmp/src5/speed_sum.pl`
- Create outputs: `C:/tmp/src5/speed_raw.tsv`、`speed.tsv`、`speed.log`

**Interfaces:**
- Consumes: `manifest.tsv` + `m3u8/*.m3u8`（Task 2）
- Produces（供 Task 4）：`speed.tsv` 列 = `site / n_ok / n_stall / 中位TTFB_ms / 中位KB/s`；`speed_raw.tsv` = 每条分片原始 5 指标 + rc

- [x] **Step 1: 写 `seg_url.pl`**（解析首分片：跟随一层 master playlist；相对路径按 m3u8 URL 拼）

```perl
use strict; use warnings;
my ($f, $base) = @ARGV;
sub join_url {
  my ($b, $s) = @_;
  return $s if $s =~ m{^https?://};
  if ($s =~ m{^/}) { my ($h) = $b =~ m{^(https?://[^/]+)}; return "$h$s" }
  my ($d) = $b =~ m{^(.*/)}; return "$d$s";
}
sub scan {
  my ($file, $b) = @_;
  open my $F, '<:raw', $file or die "$file: $!";
  my (@L, $mst);
  while (<$F>) { s/\r|\n//g; push @L, $_; $mst = 1 if /^#EXT-X-STREAM-INF/ }
  close $F;
  for my $l (@L) { next unless length $l && $l !~ /^#/; return ($mst, join_url($b, $l)) }
  return ($mst, undef);
}
my ($mst, $u) = scan($f, $base);
if (defined $u && $mst) {
  my $tmp = 'C:/tmp/src5/tmp.variant.m3u8';
  system("curl", "-sS", "-m", "20", "--ssl-no-revoke", "-L", "-A", "Mozilla/5.0", "-o", $tmp, $u) == 0 or die "variant fetch fail: $u\n";
  (undef, $u) = scan($tmp, $u);
}
print(($u // ''), "\n");
```

- [x] **Step 2: 写 `speed_probe.sh`**（每站最多 3 条不同条目的分片；首分片前有 m3u8 请求已暖链）

```bash
#!/bin/bash
UA="Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
D=C:/tmp/src5
> "$D/speed_raw.tsv"; > "$D/speed.log"
[ -s "$D/manifest.tsv" ] || { echo "manifest 空，先跑 Task 2" >&2; exit 1; }
awk -F'\t' '{c[$1]++; if (c[$1]<=3) print}' "$D/manifest.tsv" | while IFS=$'\t' read -r site title url fn; do
  seg=$(perl "$D/seg_url.pl" "$D/m3u8/$fn" "$url")
  if [ -z "$seg" ]; then
    printf "%s\t-\tNO_SEG\t-\t-\t-\t-\t-\n" "$site" >> "$D/speed_raw.tsv"; continue
  fi
  meta=$(curl -sS -m 10 --ssl-no-revoke -L -A "$UA" -o /dev/null -r 0-1572863 \
    -w "%{http_code}\t%{time_starttransfer}\t%{time_total}\t%{size_download}\t%{speed_download}" "$seg" 2>/dev/null)
  rc=$?
  printf "%s\t%s\t%s\t%d\n" "$site" "$seg" "$meta" "$rc" >> "$D/speed_raw.tsv"
  echo "[$(date +%H:%M:%S)] $site done" >> "$D/speed.log"
  sleep 0.3
done
echo SPEED_DONE >> "$D/speed.log"
```

- [x] **Step 3: 跑 + 汇总**

```bash
bash C:/tmp/src5/speed_probe.sh
```
Expected: ≤ 57 条分片（19 站 × ≤3），约 5-15 分钟。`rc=0` 正常；`rc=28`（触 -m 10）记 stall，吞吐按已下字节算**下限**。

```perl
# speed_sum.pl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
my %s;
open my $F, '<:encoding(UTF-8)', 'C:/tmp/src5/speed_raw.tsv' or die $!;
while (<$F>) {
  chomp; s/\r//g; my @c = split /\t/;
  my ($site, $url, $code, $ttfb, $total, $size, $spd, $rc) = @c;
  next if $code eq 'NO_SEG' || $size <= 0;
  my $phase = $total > $ttfb ? $total - $ttfb : $total;
  my $kbps = $phase > 0 ? $size / $phase / 1024 : 0;
  my $stall = ($rc == 28 || $rc == 18) ? 1 : 0;
  push @{ $s{$site} }, [ $ttfb, $kbps, $stall ];
}
sub med { my @v = sort { $a <=> $b } @_; return $v[int(@v/2)] }
print "site\tn_ok\tn_stall\tmedian_ttfb_ms\tmedian_kbps\n";
for my $site (sort keys %s) {
  my @a = @{ $s{$site} };
  my @ok = grep { !$_->[2] } @a;
  my $stall = grep { $_->[2] } @a;
  my @ttfb = map { $_->[0] } @a;
  my @kb = map { $_->[1] } @a;
  printf "%s\t%d\t%d\t%d\t%d\n", $site, scalar(@a), $stall, 1000*med(@ttfb), med(@kb);
}
```
```bash
perl C:/tmp/src5/speed_sum.pl > C:/tmp/src5/speed.tsv
cat C:/tmp/src5/speed.tsv
```
Expected: 有线可播的站都有行；`n_ok` ≥1 的站方有速度值。全 null 的站（如全 share 壳）在 Task 4 标"—"。

- [x] **Step 4: 记录 md5**

```bash
md5sum C:/tmp/src5/speed.tsv C:/tmp/src5/speed_raw.tsv >> C:/tmp/src5/md5s.txt
```

**执行取证（2026-10-12，全通过）：**
- 样本：48 行 raw = 16 站×3（有 m3u8 清单的站）；电影天堂/量子新域/非凡 3 站无 m3u8 清单，未进入测速循环（NO_SEG=0 行）
- 有效测速：15 站有行（`speed.tsv` 16 行含头）；樱花 3 条全 `rc=35` SSL 连接失败、`size=0` → 按 `$size<=0` 剔除，樱花无速度值（T4 标 ✗）
- stall：暴风 1 条（首条 rc=28 触 -m 10 超时、884736B/10s）、茅台 1 条（首条 rc=28、8688B/10s）；其余 13 站全部 rc=0
- 百度分片为 `.jpeg` 后缀（幻灯片形态，200 正常）；分片中位 TTFB 872ms / 245 KB/s
- md5 已登记：`speed.tsv`（72cd34a1…）、`speed_raw.tsv`（3fe3f71d…），见 `C:/tmp/src5/md5s.txt`

---

### Task 4: 重排表 + 报告 + 提交

**Files:**
- Create: `C:/tmp/src5/rerank.pl`；输出 `C:/tmp/src5/rerank.tsv`
- Create: `redtv-tv/docs/superpowers/plans/2026-10-12-src5-site-value-rerank-report.md`
- Modify: 本计划文件（勾选 checkbox、补实测数）
- Commit（redtv-tv 仓库）：两份 md

**Interfaces:**
- Consumes: `overlap_db.tsv`（T1）、`line_probe.tsv`（T2）、`speed.tsv`（T3）、`filter_rank_family.out` / `clone_out_final.tsv`（已算）
- Produces: 重排表（报告内嵌 Markdown 版 + TSV 原始版）；SRC-6 输入节

- [x] **Step 1: 写 `rerank.pl`**（合成公式：四维各自百分位排名后等权平均，原始值全列示）

综合分公式（写死在报告里，用户可自行加权）：
- P(①) = 族集"拦后去重"的百分位（高好）；
- P(②) = 新颖率 = 估算新条/拦后去重 的百分位（高好 = 与现有库重叠低）；**站间指纹重叠不入综合分**（它是冗余度，供 SRC-6）；
- P(③) = 真 m3u8 率（direct+rescued 占样本比）的百分位（高好）；
- P(④) = 中位 KB/s 的百分位（高好；无测速站记 0 并标 ✗）；
- 综合分 = mean(P①…P④)。百分位 = 比它小的站数 /（N-1），并列取中。
- 樱花行全部带 ★（500 页下限）。

```perl
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
# 读三个 TSV + family 表，产出 rerank.tsv（含综合分与四维原始值）
my (%d1, %d2, %d3, %d4, %n);
open my $A, '<:encoding(UTF-8)', 'C:/tmp/src5/overlap_db.tsv' or die $!;
# 注：overlap_db.tsv 汇总块为 printf "%-9s %8d …" 空格对齐（无 tab），故 split /\s+/
while (<$A>) { chomp; s/\r//g; my @c = split /\s+/; next unless @c >= 9 && $c[1] =~ /^\d+$/;
  my ($s, $nd, $hit, $new, $rate) = ($c[0], $c[1], $c[4], $c[5], $c[6]);
  $d1{$s} = $nd; $d2{$s} = $rate eq '-' ? 0 : $rate; $n{$s} = 1; }
close $A;
open my $B, '<:encoding(UTF-8)', 'C:/tmp/src5/line_probe.tsv' or die $!;
while (<$B>) { chomp; s/\r//g; my @c = split /\t/; next unless @c >= 9 && $c[0] ne 'site';
  my $r = $c[8] eq '-' ? 0 : $c[8]; $r =~ s/%//; $d3{$c[0]} = $r; }
close $B;
open my $C, '<:encoding(UTF-8)', 'C:/tmp/src5/speed.tsv' or die $!;
while (<$C>) { chomp; s/\r//g; my @c = split /\t/; next unless @c >= 5 && $c[0] ne 'site';
  $d4{$c[0]} = $c[4]; }
close $C;
my @s = sort keys %n;
sub pct {   # 百分位：比它小的站数/(N-1)；并列值同位
  my ($val, @all) = @_;
  my $N = scalar @all; return 0 if $N < 2;
  my $less = grep { $_ < $val } @all;
  my $eq   = grep { $_ == $val } @all;
  return ($less + ($eq-1)/2) / ($N-1);
}
my @v1 = map { $d1{$_} } @s; my @v2 = map { $d2{$_} } @s;
my @v3 = map { $d3{$_} // 0 } @s; my @v4 = map { $d4{$_} // 0 } @s;
my @rows;
for my $i (0 .. $#s) {
  my $score = (pct($v1[$i],@v1) + pct($v2[$i],@v2) + pct($v3[$i],@v3) + pct($v4[$i],@v4)) / 4;
  push @rows, [$s[$i], $d1{ $s[$i] }, $v2[$i], (defined $d3{$s[$i]} ? $d3{$s[$i]} : '-'), (defined $d4{$s[$i]} ? $d4{$s[$i]} : '-'), $score];
}
print "rank\tsite\tD1_kept\tD2_newRate%\tD3_m3u8rate%\tD4_medianKBps\tcomposite\n";
my $r = 0;
for my $x (sort { $b->[5] <=> $a->[5] } @rows) {
  printf "%d\t%s\t%d\t%.1f\t%s\t%s\t%.3f\n", ++$r, @$x[0..5];
}
```
```bash
perl C:/tmp/src5/rerank.pl > C:/tmp/src5/rerank.tsv
cat C:/tmp/src5/rerank.tsv
md5sum C:/tmp/src5/rerank.tsv >> C:/tmp/src5/md5s.txt
```
Expected: 19 行；综合分从高到低；⚠ 若 Task 1/2/3 任一产物缺站（如某站无样本），rerank.pl 会因 `$n{}` 只收 overlap 表的 19 站而漏列 → 缺失站必须在报告中说明，不许静默丢掉。

- [x] **Step 2: 写报告 `redtv-tv/docs/superpowers/plans/2026-10-12-src5-site-value-rerank-report.md`**

结构（中文，全部数字从产物文件抄，禁止手打臆造）：
1. **结论摘要**：前 5 名 / 末 5 名 + 一句话理由（各带四维值）；
2. **四维数据表**：① 族集 + 参照列、② 库重叠（key/name/新颖率）+ 站间最大指纹对、③ 真 m3u8 率（分 direct/rescued 拆列）、④ 中位 TTFB + KB/s；
3. **重排表**（rerank.tsv 转 Markdown，含公式说明）；★ 樱花注记；
4. **SRC-6 输入节**：同族簇 = {闪电资源, 最大资源, 无尽资源, 索尼资源}（指纹 98/79/79/90%）、{金鹰资源, 虎牙资源}（99%）、弱对 {至臻非凡, 天堂资源, 量子资源}（14-15%）；每簇给两边的四维值对比——供用户定主/备，只陈述数据不预设定论（含"老 5 站为至臻非凡/量子资源本体，sweep 用其同族子域代理"的映射注记）；
5. **缺口与口径注记**（Global Constraints 4/5/6 + 取证结论节全部注记）；
6. **证据文件清单**：各产物路径 + md5s（从 `C:/tmp/src5/md5s.txt` 抄）。

- [x] **Step 3: 自检报告数字与产物一致**

```bash
# 抽 3 个数字（如第一名的 D1/D3/D4）与 rerank.tsv 原始行比对
grep -E "^(1|2|19)\t" C:/tmp/src5/rerank.tsv
```
Expected: 报告表里的数字逐个能对上；对不上就是抄错，改报告。

- [x] **Step 4: 更新本计划 checkbox + 落地状态表**（把 ⬜ 改 ✅，补实测数字注记）

- [x] **Step 5: 提交（仅两份 md，redtv-tv 仓库）**

```bash
cd redtv-tv
git -c user.name=redtv-dev -c user.email=dev@redtv.local add \
  docs/superpowers/plans/2026-10-12-src5-site-value-rerank.md \
  docs/superpowers/plans/2026-10-12-src5-site-value-rerank-report.md
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "docs: SRC-5 内置价值重评——19 站四维重排计划与报告（不含代码改动）"
git log --oneline -1
```
Expected: 提交成功、不 push。

**执行取证（2026-10-12，全通过）**
- `rerank.tsv` 19 行、按综合分降序（md5 1bc13bc6…，见 `md5s.txt`）；报告结论/重排表与 TSV 排名行 1/2/3/4/5/15/16/17/18/19 逐一对账一致
- 报告六节齐（结论摘要 / 四维数据表 / 重排表+公式 / SRC-6 输入节 / 缺口与口径注记 / 证据清单）；数字全部源自产物文件（overlap_db.tsv、overlap_matrix.tsv、line_probe.tsv、speed.tsv、filter_rank_family.out、clone_out_final.tsv）
- 六站群交叉验证：`six_station_clone_check.txt` 15 对指纹仅 虎牙↔金鹰新域 6868/99%、其余 14 对全 0——"内容同源≠线路同源"已写入报告 2.3/4 节
- 提交：两份 md 随本 commit 落库（不 push）

---

## Self-Review 记录（写计划时已跑）

- **Spec 覆盖**：①✅ T0（已算）+ T4 表；②✅ T1（库重叠 + 站间矩阵 + 已有指纹）；③✅ T2；④✅ T3；"去掉搜索通道"✅ Global Constraints-1 + 报告节；重排表+报告✅ T4；SRC-6 输入✅ T4-2-4。无遗漏。
- **Placeholder 扫描**：无 TBD/TODO；每个脚本步骤含完整代码；每步有 Expected/对账判据。
- **类型一致性**：文件列名（overlap_db.tsv 9 列 / line_probe.tsv 9 列 / speed.tsv 5 列 / manifest.tsv 4 列）跨 Task 引用一致；rerank.pl 读的列位与生成文件一致。
- **已知风险**：③ 样本 n=6/站（比例有 ±粗粒度，报告注明）；④ 单机单轮（报告注明）；② 繁简残余差（报告注明）。
