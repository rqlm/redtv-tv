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
        val action = if (h.inQueue) "已在队列" else pullButton(h.key, if (h.verdict == null) "拉回" else "拉回重裁")
        "<tr><td>${esc(h.title)}</td><td>${esc(h.year ?: "缺失")}</td>" +
            "<td>${h.verdict?.wire ?: "未裁"}</td><td>$action</td></tr>"
    } + "</table>"

    private fun pullButton(key: String, label: String) =
        "<button type=\"button\" data-key=\"${esc(key)}\" onclick=\"pull(this.getAttribute('data-key'))\">$label</button>"

    fun panel(p: Panel, canRetrain: Boolean = true): String = buildString {
        append("<div class=\"panel\">")
        append("<span>存疑 ").append(p.suspects).append("</span>")
        append("<span>未裁 ").append(p.unruled).append("</span>")
        p.deferred.firstOrNull()?.let { key ->
            append("<span>稍后处理 ").append(p.deferred.size).append(" ")
            append(pullButton(key, "继续处理")).append("</span>")
        }
        append("<span>清退欠账 ").append(p.debt).append("</span>")
        append("<span>待装机生效 ").append(p.pendingInstall).append("</span>")
        append("<span>已生效 ").append(p.effective).append("</span>")
        append("<span>资产活/设备已清 ").append(p.assetLiveDevicePurged).append("</span>")
        append("<span>保留的旧词表 · ").append(p.gate.label).append("</span>")
        append("<span>ONNX 候选模型须单独验收，本页未验收</span>")
        append("<span class=\"").append(if (p.clear) "ok" else "no").append("\">")
        append(if (p.clear) "可以收工" else "还没清零").append("</span>")
        if (!canRetrain) {
            append("</div>")
            return@buildString
        }
        append("<span class=\"retrain\">")
        append("<button type=\"button\" ")
        append(if (p.retrainReady) "" else "disabled ")
        append("onclick=\"post('/retrain','')\">重训 + 回测</button>")
        append(progressControls)
        if (!p.retrainReady) {
            append("<span class=\"hint\">重训前请清空存疑、未裁和队列，清退欠账须为 0，派生表须与台账一致。</span>")
        }
        append("</span>")
        append("</div>")
    }

    private const val progressControls =
        "<span id=\"retrain-status\" role=\"status\" aria-live=\"polite\"></span>" +
            "<button type=\"button\" id=\"cancel-prep\" hidden>取消准备</button>" +
            "<button type=\"button\" id=\"check-progress\" hidden>重新核对进度</button>"

    fun running(view: Long): String =
        page("<div class=\"panel\" data-view=\"$view\" data-running>$progressControls</div>")

    fun page(body: String): String = """
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MOD-1 人工裁决</title>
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
:root{color-scheme:light dark;--ease:cubic-bezier(.2,0,0,1);--press:80ms;--focus:130ms;--content:150ms;--accent:#a52222}
html{scrollbar-gutter:stable}
body{overflow-wrap:anywhere}
.panel,.score,.meta,td{font-variant-numeric:tabular-nums}
.panel>span,.search input{min-width:0;max-width:100%;box-sizing:border-box}
.search input{width:min(100%,26rem);font:inherit;padding:.55rem .7rem}
#hits{overflow:auto;max-height:42vh}
#hits[aria-busy=true]::before{content:'正在搜索…';display:block;color:var(--accent)}
#hits td{padding:6px}
#hits td:last-child{white-space:nowrap}
.keys{line-height:2}
button,a,summary,input{transition:background-color var(--focus) var(--ease),box-shadow var(--focus) var(--ease),transform var(--press) var(--ease)}
button:enabled,summary{cursor:pointer}
#retrain-status:empty{display:none}
#retrain-status:not(:empty){display:inline-block;font-weight:bold}
button:disabled{cursor:default}
button:enabled:active{transform:scale(.97)}
:focus-visible{outline:2px solid var(--accent);outline-offset:3px}
@media (hover:hover){
  button:enabled:hover,a:hover,summary:hover{box-shadow:0 0 0 3px color-mix(in srgb,var(--accent) 20%,transparent)}
}
@keyframes arrive{from{opacity:.55;transform:translateY(3px)}}
@keyframes update{from{opacity:.6}}
.changed,.notice,.err,.confirm,details[open]>:not(summary){animation:arrive var(--content) var(--ease)}
.panel .changed,#hits.changed{animation-name:update}
.pending{position:fixed;right:12px;bottom:12px;max-width:calc(100% - 48px);z-index:1;pointer-events:none;
  padding:8px 12px;background:#303030;color:#fff;border-radius:6px;opacity:0;transition:opacity 110ms var(--ease)}
.pending.busy{opacity:1;transition-delay:180ms}
.pending.failed{opacity:1;background:#a52222;pointer-events:auto;cursor:pointer}
@media (max-width:540px){
  body{margin:10px}.panel{gap:6px}.card{padding:12px}.retrain{display:grid;gap:4px}
  .hint{margin:0}.keys span{margin-right:8px}button{min-height:40px}
}
@media (prefers-color-scheme: dark){
  :root{--accent:#ffab9d}
  body{background:#161312;color:#f6efe4}.card{background:#241f1d;border-color:#54463f}
  .panel span,.backtest th{background:#342d29}.syn,.backtest td{border-color:#54463f}
  .hint,a{color:var(--accent)}.ok,.no,.notice,.confirm{color:#211b19}
  .keys kbd{background:#50423b}.pending{background:#f6efe4;color:#211b19}.pending.failed{color:white}
}
@media (prefers-reduced-motion: reduce){
  *,*::before,*::after{transition:none!important;animation:none!important}
  button:enabled:active{transform:none;box-shadow:inset 0 0 0 2px currentColor}
}
</style></head>
<body>
<div class="pending" role="status" aria-live="polite"></div>
<div class="topbar"><button id="quit" type="button">结束本轮</button></div>
$body
<div class="search"><input id="q" placeholder="输入题名片段，回车搜索全部条目">
<div id="hits"></div></div>
<script>
function feedback(message, failed){
  var status = document.querySelector('.pending');
  if (!status) return;
  status.textContent = message;
  status.className = 'pending' + (failed ? ' failed' : message ? ' busy' : '');
}
function replacePage(html, keepSearch){
  var search = keepSearch && document.querySelector('.search');
  var wasTyping = search && document.activeElement.id === 'q';
  var before = Array.from(document.querySelectorAll('.panel>span,.card h2,.score,.syn'), function(n){return n.textContent;});
  document.body.innerHTML = html;
  if (search && document.querySelector('.search')) {
    document.querySelector('.search').replaceWith(search);
    if (wasTyping) document.getElementById('q').focus({preventScroll:true});
  }
  document.querySelectorAll('.panel>span,.card h2,.score,.syn').forEach(function(node, index){
    if (node.textContent !== before[index]) node.classList.add('changed');
  });
}
var posting = false;
var tracking = false;
var timer, checking = false, cancelRequested = false;
function lockWrites(lock){
  document.querySelectorAll('#quit,.retrain button[onclick],[data-key]').forEach(function(button){
    if (lock && !button.disabled) {
      button.dataset.locked = 'yes';
      button.disabled = true;
    } else if (!lock && button.dataset.locked) {
      button.disabled = false;
      delete button.dataset.locked;
    }
  });
}
function send(path, body){
  return fetch(path, {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'},
    body:body, credentials:'same-origin'});
}
async function track(start){
  if (checking) return;
  clearTimeout(timer);
  posting = tracking = checking = true;
  lockWrites(true);
  var view = 'view=' + encodeURIComponent(document.querySelector('[data-view]').dataset.view);
  var status = document.getElementById('retrain-status');
  var cancel = document.getElementById('cancel-prep');
  var retry = document.getElementById('check-progress');
  retry.hidden = true;
  if (start) status.textContent = '正在核对重训条件…';
  try {
    var abort = cancelRequested;
    cancelRequested = false;
    var readStatus = function(){ return fetch('/retrain/status?' + view, {cache:'no-store'}); };
    var response = start ? await send('/retrain', view) : abort ? await send('/retrain/cancel', view) :
      await readStatus();
    // 另一页可能先拿到了终态。取消来晚时只读原任务，任务已换才回首页，绝不重发写请求。
    if (!start && abort && response.status === 409) response = await readStatus();
    if (!start && response.status === 409) response = await fetch('/', {cache:'no-store'});
    if (!response.ok) throw Error();
    var text = await response.text();
    if (response.status === 202) {
      status.textContent = text;
      cancel.hidden = cancelRequested || response.headers.get('X-Can-Cancel') !== 'yes';
      timer = setTimeout(function(){track(false);}, cancelRequested ? 0 : 600);
    } else {
      replacePage(text, true);
      cancelRequested = false;
      tracking = posting = !!document.querySelector('[data-running]');
      lockWrites(tracking);
      if (tracking) timer = setTimeout(function(){track(false);}, 0);
    }
  } catch (e) {
    cancel.hidden = true;
    retry.hidden = false;
    status.textContent = '未能确认结果，请重新核对进度。不会自动重训。';
  } finally {
    checking = false;
  }
}
async function post(path, body){
  if (posting) return;
  if (path === '/retrain') return track(true);
  if (path === '/act' || path === '/pull') {
    var view = document.querySelector('[data-view]');
    if (!view) return;
    body += '&view=' + encodeURIComponent(view.dataset.view);
  }
  posting = true;
  feedback('正在处理…');
  try {
    var response = await send(path, body);
    if (!response.ok) throw Error();
    replacePage(await response.text(), false);
  } catch (e) {
    feedback('未能确认结果，请刷新核对后再操作。点击关闭', true);
  } finally {
    posting = false;
  }
}
if (document.querySelector('[data-running]')) track(false);
function quit(){
  if (posting) return;
  if (confirm('结束本轮？清零判定不受影响，下次启动会重新对账。')) { post('/quit', ''); }
}
/* 裁决后整页 innerHTML 换新，绑在旧节点上的监听随之消失，所以一律委托到 document */
document.addEventListener('click', function(e){
  if (e.target && e.target.id === 'quit') { quit(); }
  if (e.target && e.target.id === 'cancel-prep') {
    e.target.hidden = true;
    cancelRequested = true;
    track(false);
  }
  if (e.target && e.target.id === 'check-progress') track(false);
  if (e.target && e.target.matches('.pending.failed')) feedback('');
});
document.addEventListener('keydown', function(e){
  if (e.isComposing || e.ctrlKey || e.altKey || e.metaKey) return;
  if (tracking && !e.repeat && e.key === 'Enter') {
    if (e.target.id === 'q') { e.preventDefault(); go(); return; }
    if (e.target.matches('#cancel-prep,#check-progress,summary')) return;
  }
  if (e.repeat || posting) {
    if (['1','2','3','4','5','Escape','Enter','q'].indexOf(e.key) >= 0 &&
        (e.key === 'Enter' || !document.activeElement || document.activeElement.id !== 'q')) e.preventDefault();
    return;
  }
  if (e.key === 'Enter' && e.target && e.target.matches('button,a,summary')) return;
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
  var hits = document.getElementById('hits');
  var request = String(Number(hits.dataset.request || 0) + 1);
  hits.dataset.request = request;
  hits.classList.remove('changed');
  hits.setAttribute('aria-busy', 'true');
  fetch('/search?q=' + encodeURIComponent(q), {credentials:'same-origin'})
    .then(function(r){if (!r.ok) throw Error(); return r.text();})
    .then(function(t){
      if (hits.dataset.request !== request) return;
      hits.innerHTML = t;
      if (tracking) lockWrites(true);
      hits.classList.add('changed');
      hits.removeAttribute('aria-busy');
    }).catch(function(){
      if (hits.dataset.request !== request) return;
      hits.textContent = '搜索未完成，请重试。';
      hits.removeAttribute('aria-busy');
    });
}
function pull(key){ post('/pull', 'key=' + encodeURIComponent(key)); }
</script>
</body></html>
""".trimIndent()
}
