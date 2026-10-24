# FULLQA-D1 详情页交互轮（交付包 v0.4.73-offline × 雷电 × 1 轮）

- 设备：雷电 `192.168.1.52:5555`，Android 9（REDMI 25060RK16C 机型串），pid 11665 全程未重启
- 包：`84c5dad0772336abfc402f579468c8df`（起手件 `q0_identity.txt` 已复认）
- 时间窗：11:01–11:18；崩溃判据 `grep -c "FATAL EXCEPTION"` = **0**
- 日志件：`d1_logcat_raw.txt`（11:01–11:09 窗，884 行）、`d1_logcat_full.txt`（11:01–11:18 窗，1026 行）、`d1_applog.txt`（应用自有标签 14 行）

## 一、落地数总表（14 条判据，13 落地 / 1 待查）

| # | 判据 | 读数 | 结果 | 证据件 |
|---|---|---|---|---|
| 1 | UX5 详情页默认焦点在播放按钮 | `focused` = [498,610][903,709]（「继续播放 第1集」） | 落地 ×3 次观测（弹孔、女子军魂两次） | `l1a_detail_entry.xml` `l1e_focus_back_to_play.xml` `m5_focus_play.xml` + `l1a_start_111139.png` |
| 2 | UX7 线路 chip 有可见焦点态 | 金框 + 放大只在焦点那条；红填充独立于焦点 | 落地 | `l1c_focus_mtyun_111222.png`（**mtyun 金框不红 / mtm3u8 红不金框**） |
| 3 | 手选线路即时生效 | 按【确定】后红填充从 mtm3u8 → mtyun；另一条目从 ffm3u8 → bfzym3u8 | 落地 ×2 | `l1c`(前) vs `l1d_mtyun_selected_111238.png`(后)；`l1i_other_111527.png`(前) vs `m4_bfzy_sel_111612.png`(后) |
| 4 | **L1 记住上次播放线路** | 默认红 = ffm3u8 → 手选 bfzym3u8 并成功播 45s → 退出到首页 → 重进，红仍在 **bfzym3u8** | **落地（决定性正证）** | `l1i_other_111527.png` `m4_bfzy_sel_111612.png` `m7_reenter_111735.png` + `d1_applog.txt` 11:16:31 单条 PlayStart 无换线 |
| 5 | L1 语义补充：记的是**播成功**那条，不是播失败那条 | 弹孔手选 mtyun 起播即报容器不支持→自动换线到 mtm3u8；重进后红在 **mtm3u8** | 落地（口径已量化） | `l1d`(选 mtyun) `l1f_back1_111408.png` `l1h_reenter_111454.png` + `PlayerStall 触发换线` 日志 |
| 6 | A1 播放报错自动换线 | `PlayerStall: 触发换线: [ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED] 续播点814s` → 1 条 HLS 重试起播 | 落地（本轮自然命中，非注入） | `d1_applog.txt` 11:13:01–11:13:02 |
| 7 | SPEED-1 测速选优触发 | 《女子军魂》12 条线路全量测速完成并出排序（ffm3u8=142KB/s 最快，yhm3u8 SSL 异常按 0 计） | **落地**（此前挂"未触发"，本轮补上正证） | `d1_applog.txt` 11:15:25–11:15:29 |
| 8 | FLOW-12 点「看至此集」那格携带续播秒 | 进度条从 12:10 起，非 00:00 | 落地 | `d1_player_start` 帧 + `d1_focus_ep01.xml` |
| 9 | FLOW-13 返回后详情页补读续播点 | 播放器返回详情页仍显示「继续播放 第1集」+ 第01集金框「看至此集」 | 落地 ×2 | `l1f_back1.xml` `d1_reenter_detail.xml` |
| 10 | Q1 播放器返回跳详情页（两段式 BACK） | OSD 收起态首键即出播放器到详情；OSD 显示态首键只收 OSD | 落地 | `d1_back1_to_detail.xml` `d1_back2_to_detail.xml` `l1f_back1.xml` |
| 11 | NAV-1 详情页→首页一次返回 | 详情页单次 BACK 到首页（首页含「回到顶部」节点） | 落地 ×2 | `l1g_home.xml` `m6_home.xml` |
| 12 | R2 返回首页先滚后聚焦 + 位保 | `HomeFocus restore 结束 landed=true attempts=1` ×4（key=grid-1738 / grid-1533）；焦点落回离开时那张卡 | 落地 | `d1_applog.txt` + `l1g_home.xml` 焦点 [29,0][493,714] |
| 13 | BACK-1 二级页可见「‹ 返回」 | 详情页顶部 [116,60][213,105]「‹ 返回」 | 落地 ×2 | 各详情 dump 首行文本 |
| 14 | W2 起播总预算读数（真实交互路径） | 4 条：`kind=HLS 探测0ms/0次 线路已花33/31/18ms 看门狗15000ms`；`kind=PROGRESSIVE 探测703ms/1次 线路已花767ms 看门狗15000ms` | 落地（spent ≤ 4000ms ⇒ 看门狗恒读 15000，与 `PlayStartBudget` 夹取一致） | `d1_applog.txt` |

## 二、缺陷清单

本轮**未发现新缺陷**。

已知不可治项复现 1 例（非缺陷，登记在案）：
- 画面内嵌广告：`d1_back1_detail_110628.png` 顶部烧在画面里的「五大联赛、NBA、六合彩、真人百家乐、牛牛、炸金花」。AD-SKIP 只治 HLS 拼流，画面内嵌治不了（既有裁定）。
- 同帧配套：`HlsAdSkimmer: 播放表响应 HTTP 404，本轮不跳广告`（mtm3u8 线路播放表 404，按设计降级不跳，不崩）。

## 三、待查项（只取证，未断言根因）

1. **测速后 chip 顺序与测速排序不完全一致**：11:15:29 测速排序 ffm3u8(142)>lzm3u8(129)>dyttm3u8(115)>bfzym3u8(96)>…，但 11:17:35 重进后 chip 顺序为 bfzym3u8、yhm3u8、ffm3u8、lzm3u8、dyttm3u8、snm3u8、zuidam3u8（yhm3u8 测得 0KB/s 却在第 2 位）。可能是 SRC-6 主/备 role 先分组、组内再按测速，但本轮没读代码确认，**不下结论**。要复现只需：同一条目连续两次进详情页比顺序。

## 四、仪器口径更正（本轮踩到的取证坑，后续各轮起生效）

1. **`adb pull` 的宿主目标路径在 `MSYS2_ARG_CONV_EXCL='*'` 下不会被转换** ⇒ 绝对 git-bash 路径静默失败（文件不落盘、无报错）。改法：先 `cd "$D"` 再 `adb pull /sdcard/x.xml 相对名.xml`。本轮 `l1a` 第一次就是这么丢的。
2. **成对截图 md5 相同必须当场判定是"页面本来就一样"还是"按键没落地"**：
   - `d1_detail_focus_chip_1108.png` == `d1_detail_chip_sel_1109.png` ⇒ 当时 mtm3u8 已是选中态，那一次【确定】是空操作 ⇒ **原先记的"手选线路生效"证据不独立，本轮已用 mtyun / bfzym3u8 两个可区分目标重做**。
   - `d1_home_back_1105.png` == `d1_detail_back_home_110752.png` ⇒ 首页是静态页，同帧是位保的**正证**不是失败。
3. **部分证据件文件名与内容不符**（早期手写名遗留）：`d1_after_totop.xml`、`d1_focus_down1.xml` 内容其实是**详情页**；`d1_totop_1106.png` 是详情页帧。首页回顶的正证改用 `d1_left_to_totop.xml`（首页，焦点 [29,0][493,714]）+ `d1_back_to_home.xml`。**这些名字作废，以内容签名为准**（判页用「播放线路」「回到顶部」两个独有文案）。
4. 截图文件名时间一律 `$(date '+%H%M%S')` 生成（设备时钟 == 宿主时钟，10-24 已核）。

## 五、本轮对设备片库的副作用（既定）

- 《弹孔》第1集进度推进（12:10 → 13:08 → 续播点 814s 一系），线路记忆 = mtm3u8。
- 《女子军魂》播放 45s：进度写入 + 线路记忆 = bfzym3u8 + **进入首页「继续观看」** ⇒ 后续轮的首页卡片数基线需按"继续观看 ≥ 7 张"重取，不能再用 q0 的 6 张。
- 未点任何带清退/删除性质的按钮。
