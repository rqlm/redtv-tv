param(
    [Parameter(Mandatory=$true)][string]$LogcatFile,
    [Parameter(Mandatory=$true)][string]$Label
)
$noise = @('libnb','nativebridge','houdini','Zygote','chatty','Choreographer','RenderThread',
           'OpenGLRenderer','EGL_emulation','HostConnection','vndksupport','ProfileInstaller',
           'libnativeloader','NetworkSecurityConfig','com.redtv.tv','ConfigStore','WM-Schedulers',
           'WM-PackageManagerHelper','WM-SystemJobService','WM-WorkerWrapper','WM-NetworkObserver',
           'HMIE','HYPUS','InsetsController','ImeTracker','System.err','art','Linker','crashdump_x86_64')

$lines = Get-Content $LogcatFile
$app = @(); $total = @{V=0;D=0;I=0;W=0;E=0}
foreach ($l in $lines) {
    if ($l -match '^([VDIWEFA])/([^ (]*)\(') {
        $lv = $matches[1]; $tag = $matches[2]
        if ($total.ContainsKey($lv)) { $total[$lv] = [int]$total[$lv] + 1 }
        if (($lv -eq 'V' -or $lv -eq 'D' -or $lv -eq 'I') -and ($noise -notcontains $tag)) { $app += $l }
    }
}
"[$Label] total=$($lines.Count)  V=$($total['V']) D=$($total['D']) I=$($total['I']) W=$($total['W']) E=$($total['E'])"
"[$Label] 业务 tag V/D/I 行数 = $($app.Count)"
$app | ForEach-Object { if ($_ -match '^([VDI])/([^ (]*)\(') { "$($matches[1])|$($matches[2])" } } |
    Group-Object | Sort-Object Count -Descending | ForEach-Object { "   $($_.Count)`t$($_.Name)" }
"--- 明细 ---"
$app | ForEach-Object { "   $_" }
