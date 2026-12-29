package com.redtv.tv.trainer

/**
 * 单页渲染。全部内联、全部服务端转义：库里的题名/简介是**外部源站写的**，
 * 一条 `<script>` 混进简介就能拿本机窗口的写权限，那不是"显示不好看"而是"能改片库"。
 *
 * Kotlin 原始字符串里不许出现反引号，所以下面 JS 一律用单引号与字符串拼接写。
 */
object ReviewPage {

    const val CSP = "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'"

    fun url(token: String) = "http://${RequestGuard.hostValue()}/?t=$token"

    fun esc(v: String): String = buildString(v.length) {
        for (c in v) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /** 简介/说明里的换行在转义之后再变成 br，免得把用户文本里的 \n 当结构 */
    private fun text(v: String): String = esc(v).replace("\r\n", "\n").replace("\n", "<br>")

    fun badges(e: Evidence): String = listOf(
        if (e.doubanListed) "片单命中" else "片单未命中",
        if (e.synopsisListed) "简介命中" else "简介缺失",
        if (e.longTitle) "长标题" else "题名不长"
    ).joinToString(" · ")

    private val actionRow = Action.values().joinToString("") { a ->
        "<kbd>${a.key}</kbd><span>${a.label()}</span>"
    }

    fun card(
        c: Candidate,
        sameKey: List<String>,
        ruledHint: String?,
        confirm: String?,
        error: String?,
        notice: String?
    ): String = buildString {
        append("<div class=\"card\">")
        if (error != null) append("<div class=\"err\">").append(esc(error)).append("</div>")
        if (notice != null) append("<div class=\"notice\">").append(esc(notice)).append("</div>")
        append("<h2>").append(esc(c.row.title)).append("</h2>")
        append("<p class=\"meta\">年份 ").append(esc(c.row.year ?: "缺失"))
        append(" · 来源 ").append(esc(c.row.sourceName.ifBlank { "未知" }))
        append(" · 分类 ").append(esc(c.row.category.ifBlank { "无" }))
        append(" · 集数 ").append(c.row.episodeCount)
        append(" · 线路 ").append(c.row.lineCount)
        append(" · ").append(if (c.row.fromDevice) "设备库" else "预置库")
        append(" · id ").append(esc(c.row.id)).append("</p>")
        // 读数必须自带方向口径（B12-fix1 / I-2）：旧语义「越大越该留」与新语义「越大越该退」
        // 在界面上是同一个数、相反的判断，只给数等于让裁决人拿旧直觉裁新分数。
        append("<p class=\"score\">模型读数 score=").append(ReviewIo.formatScore(c.score))
        append("（符合度：越低越该退）")
        append(" reason=").append(esc(c.reason.ifBlank { "无片段命中" })).append("</p>")
        append("<p class=\"badges\">").append(badges(c.evidence)).append("</p>")
        if (sameKey.isNotEmpty()) {
            append("<p class=\"samekey\">同名不同年：")
            append(sameKey.joinToString(" / ") { esc(it) })
            append("</p>")
        }
        if (ruledHint != null) append("<p class=\"ruled\">").append(esc(ruledHint)).append("</p>")
        append("<div class=\"syn\">").append(text(c.row.description.ifBlank { "（源站无简介）" })).append("</div>")
        if (confirm != null) append("<div class=\"confirm\">").append(esc(confirm)).append("</div>")
        append("<div class=\"keys\">").append(actionRow).append("</div>")
        append("</div>")
    }

    /**
     * 搜索命中行。
     *
     * 键 = `normTitle(题名) + "|" + 年份`，而 `VideoNormalizer.normTitle` 不过滤 `"` `<` `>` `=`：
     * 键一旦拼进 inline handler 的 JS 字面量（`onclick="pull('…')"`），就能闭合属性、塞进事件属性，
     * 而 CSP 放行 inline script——爬来的题名等于能在有同源写权限的裁决窗口里执行脚本。
     *
     * 所以键不进 JS 源码，只以转义后的 `data-key` 属性传，JS 侧从属性取回（属性值天然带还原，
     * 取回后仍走 `encodeURIComponent` 上行）。
     */
    fun searchHits(hits: List<SearchHit>): String = "<table>" + hits.joinToString("") { h ->
        "<tr><td>${esc(h.title)}</td><td>${esc(h.year ?: "缺失")}</td>" +
            "<td>${h.verdict?.wire ?: "未裁"}</td>" +
            "<td><a href=\"#\" data-key=\"${esc(h.key)}\" " +
            "onclick=\"pull(this.getAttribute('data-key'))\">拉回重裁</a></td></tr>"
    } + "</table>"

    fun panel(p: Panel): String = buildString {
        append("<div class=\"panel\">")
        append("<span>存疑 ").append(p.suspects).append("</span>")
        append("<span>未裁 ").append(p.unruled).append("</span>")
        append("<span>清退欠账 ").append(p.debt).append("</span>")
        append("<span>待装机生效 ").append(p.pendingInstall).append("</span>")
        append("<span>已生效 ").append(p.effective).append("</span>")
        append("<span>资产活/设备已清 ").append(p.assetLiveDevicePurged).append("</span>")
        append("<span>开窗时旧词表最近一次回测 ").append(if (p.gateGreen) "绿" else "红").append("</span>")
        append("<span class=\"").append(if (p.clear) "ok" else "no").append("\">")
        append(if (p.clear) "可以收工" else "还没清零").append("</span>")
        append("<span class=\"retrain\">")
        append("<button type=\"button\" ")
        append(if (p.retrainReady) "" else "disabled ")
        append("onclick=\"post('/retrain','')\">重训 + 回测</button>")
        if (!p.retrainReady) {
            append("<span class=\"hint\">前置四条：存疑 0、未裁 0、清退欠账 0、队列为空（回测绿不是前置）</span>")
        }
        append("</span>")
        append("</div>")
    }

    fun page(body: String): String = """
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><title>MOD-1 人工裁决</title>
<meta http-equiv="Content-Security-Policy" content="$CSP">
<style>
body{font-family:sans-serif;margin:16px;background:#fafafa;color:#111}
.topbar{display:flex;justify-content:flex-end;margin-bottom:8px}
.topbar button{background:#b71c1c;color:#fff;border:0;border-radius:4px;padding:6px 12px;cursor:pointer}
.card{background:#fff;border:1px solid #ddd;border-radius:8px;padding:16px;max-width:900px}
.backtest{max-width:1200px;margin:12px 0;overflow-x:auto;overflow-wrap:anywhere}
.backtest table{width:100%;border-collapse:collapse;font-size:14px}
.backtest th,.backtest td{padding:8px;text-align:left;border-bottom:1px solid #ddd}
.backtest th{white-space:nowrap;background:#eee}
.backtest summary{cursor:pointer;margin-top:12px}
.panel{display:flex;flex-wrap:wrap;gap:12px;margin-bottom:12px;font-size:14px}
.panel span{background:#eee;padding:4px 8px;border-radius:4px}
.ok{background:#c8e6c9 !important}.no{background:#ffcdd2 !important}
.hint{color:#b71c1c;font-size:12px;margin-left:8px}
.err{background:#b71c1c;color:#fff;padding:8px;border-radius:4px}
.notice{background:#fff3cd;padding:8px;border-radius:4px}
.confirm{background:#ffe0b2;padding:10px;border-radius:4px;font-weight:bold}
.syn{border-top:1px solid #eee;padding-top:8px;line-height:1.6;max-height:40vh;overflow:auto}
.keys{margin-top:12px}.keys kbd{background:#333;color:#fff;padding:2px 6px;border-radius:3px}
.keys span{margin:0 12px 0 4px}
.search{margin-bottom:12px}
h2{margin:0 0 6px}
</style></head>
<body>
<div class="topbar"><button id="quit" type="button">结束本轮</button></div>
$body
<div class="search"><input id="q" placeholder="题名包含匹配，回车搜索已裁决条目">
<div id="hits"></div></div>
<script>
function post(path, body){
  return fetch(path, {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'},
    body:body, credentials:'same-origin'}).then(function(r){return r.text()}).then(function(t){document.body.innerHTML=t;});
}
function quit(){
  if (confirm('结束本轮？清零判定不受影响，下次启动会重新对账。')) { post('/quit', ''); }
}
/* 裁决后整页 innerHTML 换新，绑在旧节点上的监听随之消失，所以一律委托到 document */
document.addEventListener('click', function(e){
  if (e.target && e.target.id === 'quit') { quit(); }
});
document.addEventListener('keydown', function(e){
  if (document.activeElement && document.activeElement.id === 'q') {
    if (e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); go(); }
    return;
  }
  var k = e.key === 'Escape' ? 'Esc' : (e.key === 'Enter' ? 'Enter' : e.key);
  if (k === 'q') { quit(); return; }
  if (['1','2','3','4','5','Esc','Enter'].indexOf(k) >= 0) { e.preventDefault(); post('/act', 'key=' + encodeURIComponent(k)); }
});
function go(){
  var q = document.getElementById('q').value;
  fetch('/search?q=' + encodeURIComponent(q), {credentials:'same-origin'})
    .then(function(r){return r.text()})
    .then(function(t){document.getElementById('hits').innerHTML=t;});
}
function pull(key){ post('/pull', 'key=' + encodeURIComponent(key)); }
</script>
</body></html>
""".trimIndent()
}
